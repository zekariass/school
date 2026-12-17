package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.payments.infrastructure.SimulatedPaymentProvider;
import com.nemaz.school.support.ControllableBusyTimes;
import com.nemaz.school.support.Persona;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutoring.application.LessonJobs;
import com.nemaz.school.tutoring.application.LessonPayments;
import com.nemaz.school.tutoring.application.PlatformLessons;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * The individual-lesson tests (M46): the marketplace, its payments and the directory switched on for the platform (and back to the
 * shipped defaults afterwards), the simulated payment provider enabled for the tutor country, tutors in the directory made with SQL (the
 * onboarding has its own tests) with an online service open every day in UTC, families through the real API, and the clock and the
 * jobs driven by the test. Everything the tests write about bookings is removed afterwards (the ledgers through the replica role, in the
 * test's own transaction).
 */
abstract class BookingTestSupport extends TutoringTestSupport {

	static final String BOOKINGS = "/api/v1/tutoring/bookings";

	static final String LESSONS = "/api/v1/tutoring/lessons";

	static final String WALLET = "/api/v1/tutoring/wallet";

	static final String PLATFORM = "/api/v1/platform/tutoring";

	static final String COUNTRY = "ET";

	/** The keys a test may change (platform scope and the tutor country). */
	static final List<String> KEYS = List.of("tutoring.payments_enabled", "tutor_directory.enabled", "tutoring.commission_enabled", "tutoring.commission_bps",
			"tutoring.cancel_free_hours", "tutoring.hold_minutes", "tutoring.earnings_hold_days", "tutoring.settlement_wait_hours", "tutoring.holds_per_hour",
			"tutoring.max_live_holds", "tutoring.refund_second_approval_minor", "classroom.join_opens_minutes", "tutoring.min_tutor_presence_pct");

	@Autowired
	protected SimulatedPaymentProvider provider;

	@Autowired
	protected ControllableRateLimitStore rateLimits;

	@Autowired
	protected ControllableBusyTimes busy;

	@Autowired
	protected LessonJobs jobs;

	@Autowired
	protected LessonPayments payments;

	@Autowired
	protected PlatformLessons platform;

	@BeforeEach
	void lessonsOn() {
		resetLessonSettings();
		set("tutoring.payments_enabled", true);
		set("tutor_directory.enabled", true);
		this.jdbc.update("""
				insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values (?, 'SIMULATED', true, 0)
				on conflict (country_code, provider_code) do update set is_enabled = true""", COUNTRY);
	}

	@AfterEach
	void lessonsOff() {
		this.provider.reset();
		this.clock.reset();
		this.rateLimits.restore();
		this.busy.reset();
		resetLessonSettings();
		wipeLessons();
	}

	protected void resetLessonSettings() {
		for (String key : KEYS) {
			for (SettingScope scope : List.of(SettingScope.platform(), SettingScope.country(COUNTRY))) {
				try {
					this.settings.clear(key, scope, this.personas.platformAdmin().userId());
				}
				catch (com.nemaz.school.common.error.ApiException ex) {
					// nothing to clear
				}
			}
		}
	}

	/** Removes every booking and what hangs off it (the append-only ledgers in the test's own transaction, as the README allows). */
	protected void wipeLessons() {
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from tutor_wallet_entries");
			this.jdbc.update("delete from tutoring_refunds");
			this.jdbc.update("delete from tutoring_disputes");
			this.jdbc.update("delete from payment_transactions where payment_id in (select id from payments where payable_type = 'TUTORING_BOOKING')");
			this.jdbc.update("delete from payment_webhook_events where payment_id in (select id from payments where payable_type = 'TUTORING_BOOKING')");
			this.jdbc.update("delete from payments where payable_type = 'TUTORING_BOOKING'");
			this.jdbc.update("delete from tutor_time_blocks");
			this.jdbc.update("delete from tutoring_bookings");
			String rooms = "select id from classroom_rooms where owner_type = 'TUTORING_BOOKING'";
			this.jdbc.update("delete from classroom_presence where seat_id in (select id from classroom_seats where room_id in (" + rooms + "))");
			this.jdbc.update("delete from classroom_usage where room_id in (" + rooms + ")");
			this.jdbc.update("update classroom_webhook_events set room_id = null where room_id in (" + rooms + ")");
			this.jdbc.update("delete from classroom_seats where room_id in (" + rooms + ")");
			this.jdbc.update("delete from classroom_rooms where owner_type = 'TUTORING_BOOKING'");
		});
	}

	// --- tutors --------------------------------------------------------------------------------------

	record Tutor(Persona persona, UUID serviceId) {

		UUID id() {
			return this.persona.userId();
		}

	}

	/**
	 * A tutor in the directory of the tutor country (VERIFIED, LISTED, a live run), open every day from 00:00 to 23:30 UTC, with one ACTIVE
	 * online video service priced 35,000 for 60 minutes and 20,000 for 30, no notice, a horizon of 30 days and the given buffer. With
	 * {@code minors} every requirement marked "required for minors" in the country is ACCEPTED in the tutor's request.
	 */
	protected Tutor tutor(String label, int bufferMinutes, boolean minors, String... ageGroups) {
		Persona tutor = this.personas.newUser(label);
		UUID id = tutor.userId();
		this.jdbc.update("""
				insert into tutor_profiles (user_id, country_code, headline, bio, adult_confirmed_at, verification_status, verified_at, listing_status,
				                            listing_content_rev)
				values (?, ?, 'Maths', 'Maths lessons', now(), 'VERIFIED', now(), 'LISTED', 1)""", id, COUNTRY);
		this.jdbc.update("""
				insert into subscriptions (plan_id, subscriber_type, tutor_id, status, current_period_start, current_period_end, grace_ends_at)
				select id, 'TUTOR', ?, 'ACTIVE', now() - interval '1 day', now() + interval '10 years', now() + interval '10 years 7 days'
				  from subscription_plans where code = 'TUTOR_PRO'""", id);
		for (int day = 1; day <= 7; day++) {
			this.jdbc.update("insert into tutor_availability (tutor_id, day_of_week, start_time, end_time, timezone) values (?, ?, '00:00', '23:30', 'UTC')", id, day);
		}
		UUID subject = Ids.newId();
		this.jdbc.update("insert into tutor_subjects (id, tutor_id, subject_name) values (?, ?, 'Maths')", subject, id);
		UUID service = Ids.newId();
		this.jdbc.update("""
				insert into tutor_services (id, tutor_id, delivery_mode, media_format, status, min_notice_hours, booking_horizon_days, buffer_minutes, age_groups)
				values (?, ?, 'ONLINE', 'VIDEO', 'ACTIVE', 0, 30, ?, ?)""", service, id, bufferMinutes,
				(ageGroups.length == 0) ? null : ageGroupsArray(ageGroups));
		this.jdbc.update("insert into tutor_service_subjects (service_id, tutor_subject_id) values (?, ?)", service, subject);
		this.jdbc.update("insert into tutor_service_prices (service_id, duration_minutes, price_minor, currency_code) values (?, 60, 35000, 'ETB'), (?, 30, 20000, 'ETB')",
				service, service);
		if (minors) {
			clearForMinors(id);
		}
		return new Tutor(tutor, service);
	}

	private java.sql.Array ageGroupsArray(String... groups) {
		return this.jdbc.execute((java.sql.Connection c) -> c.createArrayOf("text", groups));
	}

	protected Tutor tutor(String label) {
		return tutor(label, 0, true);
	}

	/** A VERIFIED request of the tutor in which every requirement "required for minors" of the country is ACCEPTED. */
	protected void clearForMinors(UUID tutorId) {
		UUID request = Ids.newId();
		this.jdbc.update("""
				insert into tutor_verification_requests (id, tutor_id, country_code, status, submitted_at, reviewed_at) values (?, ?, ?, 'VERIFIED', now(), now())""",
				request, tutorId, COUNTRY);
		for (UUID requirement : this.jdbc.queryForList("select id from verification_requirements where country_code = ? and required_for_minors", UUID.class,
				COUNTRY)) {
			UUID media = Ids.newId();
			this.jdbc.update("""
					insert into media (id, owner_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, size_bytes, status,
					                   original_filename, page_count)
					values (?, ?, 'VERIFICATION_DOC', 'USER', ?, 'school-media-test', ?, 'application/pdf', 'DOCUMENT', 1000, 'READY', 'doc.pdf', 1)""", media,
					tutorId, tutorId, "users/" + tutorId + "/verification-doc/" + media + "/original");
			this.jdbc.update("insert into tutor_verification_documents (request_id, requirement_id, media_id, status) values (?, ?, ?, 'ACCEPTED')", request,
					requirement, media);
		}
	}

	// --- families ------------------------------------------------------------------------------------

	static final String FAMILY_NOTICE = "/api/v1/tutoring/family-notice";

	/** A verified adult who accepted the family notice of online lessons (as every booking family must first). */
	@Override
	protected Persona adult(String label) {
		Persona p = unnoticedAdult(label);
		try {
			acceptNotice(p);
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
		return p;
	}

	/** A verified adult who has not accepted the family notice yet. */
	protected Persona unnoticedAdult(String label) {
		return super.adult(label);
	}

	protected void acceptNotice(Persona p) throws Exception {
		JsonNode notice = call(HttpMethod.GET, FAMILY_NOTICE, p, null, 200);
		call(HttpMethod.POST, FAMILY_NOTICE + "/accept", p, map("versionId", notice.get("versionId").asString()), 200);
	}

	// --- times ---------------------------------------------------------------------------------------

	/** A start on the half-hour grid: {@code days} days from today (UTC) at {@code hour}:00 UTC. */
	protected Instant at(int days, int hour) {
		return this.clock.instant().truncatedTo(ChronoUnit.DAYS).plus(Duration.ofDays(days)).plus(Duration.ofHours(hour));
	}

	// --- calls ---------------------------------------------------------------------------------------

	protected UUID learner(Persona family, String firstName) throws Exception {
		return id(own(family, firstName, java.time.LocalDate.now(java.time.ZoneOffset.UTC).getYear() - 10, 3));
	}

	protected UUID selfLearner(Persona family) throws Exception {
		return id(call(HttpMethod.POST, LEARNERS, family, map("kind", "SELF"), 201));
	}

	protected JsonNode hold(Persona family, UUID learner, Tutor tutor, Instant start, int duration, int status) throws Exception {
		return call(HttpMethod.POST, BOOKINGS, family,
				map("learnerId", learner, "tutorId", tutor.id(), "serviceId", tutor.serviceId(), "durationMinutes", duration, "startsAt", start.toString()), status);
	}

	protected UUID held(Persona family, UUID learner, Tutor tutor, Instant start) throws Exception {
		JsonNode held = hold(family, learner, tutor, start, 60, 201);
		assertThat(held.get("status").asString()).isEqualTo("HELD");
		return id(held);
	}

	protected JsonNode startPayment(Persona family, UUID booking, int status) throws Exception {
		return call(HttpMethod.POST, "/api/v1/payments", family, map("payableType", "TUTORING_BOOKING", "payableId", booking), status);
	}

	protected String reference(UUID paymentId) {
		return this.jdbc.queryForObject("select merchant_reference from payments where id = ?", String.class, paymentId);
	}

	/** Pays through the simulated provider (the server verifies with it) and waits until the booking is settled; the payment id. */
	protected UUID pay(Persona family, UUID booking) throws Exception {
		UUID payment = id(startPayment(family, booking, 201));
		this.provider.succeed(reference(payment));
		JsonNode confirmed = call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		assertThat(confirmed.get("status").asString()).isEqualTo("SUCCEEDED");
		awaitStatus(booking, "CONFIRMED");
		return payment;
	}

	/** A held lesson paid and confirmed: the booking id. */
	protected UUID booked(Persona family, UUID learner, Tutor tutor, Instant start) throws Exception {
		UUID booking = held(family, learner, tutor, start);
		pay(family, booking);
		return booking;
	}

	protected String status(UUID booking) {
		return this.jdbc.queryForObject("select status from tutoring_bookings where id = ?", String.class, booking);
	}

	protected void awaitStatus(UUID booking, String status) {
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(status(booking)).isEqualTo(status));
	}

	protected int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

	protected long ledger(UUID booking, String type) {
		Long n = this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from tutor_wallet_entries where booking_id = ? and entry_type = ?", Long.class,
				booking, type);
		return (n != null) ? n : 0;
	}

	protected int notices(UUID user, String type) {
		return count("select count(*) from notifications where user_id = ? and type_code = ?", user, type);
	}

	/** Joins and answers the response status (the body when 200 is checked by the caller). */
	protected org.springframework.mock.web.MockHttpServletResponse join(Persona who, UUID booking, boolean observe) throws Exception {
		return perform(HttpMethod.POST, BOOKINGS + "/" + booking + "/join", who, map("observe", observe)).andReturn().getResponse();
	}

	/** A verified presence interval of the seat of {@code userId} in the booking's room (what a provider notice would write). */
	protected void present(UUID booking, UUID userId, Instant from, Instant to) {
		UUID seat = this.jdbc.queryForObject("""
				select s.id from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_type = 'TUTORING_BOOKING' and r.owner_id = ? and s.subject_user_id = ? limit 1""", UUID.class, booking, userId);
		this.jdbc.update("insert into classroom_presence (id, seat_id, peer_id, joined_at, left_at, source) values (?, ?, ?, ?, ?, 'WEBHOOK')", Ids.newId(), seat,
				"peer-" + Ids.newId().toString().substring(0, 8), Timestamp.from(from), Timestamp.from(to));
	}

	/** The nightly reconciliation covered the booking's room. */
	protected void reconciled(UUID booking) {
		this.jdbc.update("update classroom_rooms set reconciled_at = now() where owner_type = 'TUTORING_BOOKING' and owner_id = ?", booking);
	}

	/** A platform administrator of its own (holds platform.tutoring.finance and platform.tutoring.manage); a new person on each call. */
	protected Persona admin(String label) {
		return this.personas.withRole(label, "PLATFORM_ADMIN", com.nemaz.school.common.security.AccessScope.platform());
	}

}
