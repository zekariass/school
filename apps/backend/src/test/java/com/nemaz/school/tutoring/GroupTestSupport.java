package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutoring.application.GroupJobs;
import com.nemaz.school.tutoring.application.GroupPayments;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * The group-class tests (M47) on top of the lessons' support: group classes and the price floor's exchange rate switched on for the
 * platform (and back afterwards), classes made through the API or published with SQL, weekly times published through the API, families
 * through the real API and the payment core's simulated provider, the clock and the jobs driven by the test. Everything the tests write
 * about group classes is removed afterwards (before the lessons' own clean-up).
 */
abstract class GroupTestSupport extends BookingTestSupport {

	static final String TEACHING = "/api/v1/tutoring/teaching";

	static final String CLASSES = "/api/v1/tutoring/group-classes";

	static final String ENROLMENTS = "/api/v1/tutoring/group-enrolments";

	static final String SESSIONS = "/api/v1/tutoring/group-sessions";

	static final String PLATFORM_GROUPS = "/api/v1/platform/tutoring";

	static final List<String> GROUP_KEYS = List.of("tutoring.group_classes_enabled", "classroom.cost.fx.ETB", "tutoring.group_max_learners",
			"tutoring.group_max_sessions", "classroom.presets.group_learner_video", "classroom.presets.learner_video", "classroom.presets.host_video",
			"classroom.presets.group_observer");

	@Autowired
	protected GroupJobs groupJobs;

	@Autowired
	protected GroupPayments groupPayments;

	@BeforeEach
	void groupsOn() {
		resetGroupSettings();
		set("tutoring.group_classes_enabled", true);
		set("classroom.cost.fx.ETB", 130);
	}

	@AfterEach
	void groupsOff() {
		resetGroupSettings();
		wipeGroups();
	}

	protected void resetGroupSettings() {
		for (String key : GROUP_KEYS) {
			try {
				this.settings.clear(key, SettingScope.platform(), this.personas.platformAdmin().userId());
			}
			catch (com.nemaz.school.common.error.ApiException ex) {
				// nothing to clear
			}
		}
	}

	protected void wipeGroups() {
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from tutor_wallet_entries where group_enrolment_id is not null");
			this.jdbc.update("delete from tutoring_disputes where group_enrolment_id is not null");
			this.jdbc.update("delete from tutoring_refunds where group_enrolment_id is not null");
			this.jdbc.update("delete from payment_transactions where payment_id in (select id from payments where payable_type = 'GROUP_ENROLMENT')");
			this.jdbc.update("delete from payment_webhook_events where payment_id in (select id from payments where payable_type = 'GROUP_ENROLMENT')");
			this.jdbc.update("delete from payments where payable_type = 'GROUP_ENROLMENT'");
			this.jdbc.update("delete from tutoring_group_places");
			this.jdbc.update("delete from tutoring_learner_blocks");
			this.jdbc.update("delete from tutoring_group_enrolments");
			this.jdbc.update("delete from tutor_time_blocks where source_type = 'GROUP_SESSION'");
			String rooms = "select id from classroom_rooms where owner_type = 'GROUP_SESSION'";
			this.jdbc.update("delete from classroom_presence where seat_id in (select id from classroom_seats where room_id in (" + rooms + "))");
			this.jdbc.update("delete from classroom_usage where room_id in (" + rooms + ")");
			this.jdbc.update("update classroom_webhook_events set room_id = null where room_id in (" + rooms + ")");
			this.jdbc.update("delete from classroom_seats where room_id in (" + rooms + ")");
			this.jdbc.update("delete from classroom_rooms where owner_type = 'GROUP_SESSION'");
			this.jdbc.update("delete from tutoring_group_sessions");
			this.jdbc.update("delete from tutoring_group_sections");
			this.jdbc.update("delete from tutoring_group_classes");
		});
	}

	// --- classes and weekly times -------------------------------------------------------------------

	protected UUID subjectOf(Tutor tutor) {
		return this.jdbc.queryForObject("select id from tutor_subjects where tutor_id = ? limit 1", UUID.class, tutor.id());
	}

	/** A PUBLISHED class of the tutor (written with SQL: the review has its own test), video, 60 minutes, for children (D64). */
	protected UUID publishedClass(Tutor tutor, String title, int min, int max, long pricePerSession) {
		return publishedClass(tutor, title, min, max, pricePerSession, "{PRIMARY,LOWER_SECONDARY,UPPER_SECONDARY}");
	}

	/** The same with the given age groups (a text-array literal: {ADULT} or children's groups). */
	protected UUID publishedClass(Tutor tutor, String title, int min, int max, long pricePerSession, String ageGroups) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into tutoring_group_classes (id, tutor_id, title, description, tutor_subject_id, age_groups, media_format, price_per_session_minor,
				                                    currency_code, country_code, session_minutes, min_learners, max_learners, status, submitted_at, published_at, approved_rev)
				values (?, ?, ?, 'Weekly practice in a small group', ?, cast(? as text[]), 'VIDEO', ?, 'ETB', ?, 60, ?, ?, 'PUBLISHED', now(), now(), 1)""", id,
				tutor.id(), title, subjectOf(tutor), ageGroups, pricePerSession, COUNTRY, min, max);
		return id;
	}

	/** A weekly time created and published through the API: {@code count} sessions from the day {@code days} ahead at {@code hour}:00 UTC. */
	protected UUID publishedSection(Tutor tutor, UUID classId, int days, int hour, int count, Instant deadline) throws Exception {
		Instant first = at(days, hour);
		LocalDate date = LocalDate.ofInstant(first, ZoneOffset.UTC);
		JsonNode created = call(HttpMethod.POST, TEACHING + "/group-classes/" + classId + "/sections", tutor.persona(), map("dayOfWeek", date.getDayOfWeek().getValue(),
				"startTime", LocalTime.of(hour, 0).toString(), "timeZone", "UTC", "firstSessionOn", date.toString(), "sessionCount", count, "enrolmentDeadline",
				(deadline == null) ? null : deadline.toString()), 201);
		assertThat(created.get("status").asString()).isEqualTo("DRAFT");
		JsonNode published = call(HttpMethod.POST, TEACHING + "/group-sections/" + id(created) + "/publish", tutor.persona(), null, 200);
		assertThat(published.get("status").asString()).isEqualTo("OPEN");
		return id(published);
	}

	protected List<UUID> sessionsOf(UUID section) {
		return this.jdbc.queryForList("select id from tutoring_group_sessions where section_id = ? order by seq", UUID.class, section);
	}

	// --- families ------------------------------------------------------------------------------------

	protected JsonNode enrol(Persona family, UUID learner, UUID section, int status) throws Exception {
		return call(HttpMethod.POST, ENROLMENTS, family, map("learnerId", learner, "sectionId", section), status);
	}

	/** Pays an enrolment through the simulated provider and waits until it is settled; the payment id. */
	protected UUID payEnrolment(Persona family, UUID enrolment, String expected) throws Exception {
		UUID payment = id(call(HttpMethod.POST, "/api/v1/payments", family, map("payableType", "GROUP_ENROLMENT", "payableId", enrolment), 201));
		this.provider.succeed(reference(payment));
		JsonNode confirmed = call(HttpMethod.POST, "/api/v1/payments/" + payment + "/confirm", family, null, 200);
		assertThat(confirmed.get("status").asString()).isEqualTo("SUCCEEDED");
		awaitEnrolment(enrolment, expected);
		return payment;
	}

	/** A family with a learner enrolled and paid: the enrolment id. */
	protected UUID enrolled(Persona family, UUID learner, UUID section) throws Exception {
		UUID enrolment = id(enrol(family, learner, section, 201));
		payEnrolment(family, enrolment, "CONFIRMED");
		return enrolment;
	}

	protected String enrolmentStatus(UUID enrolment) {
		return this.jdbc.queryForObject("select status from tutoring_group_enrolments where id = ?", String.class, enrolment);
	}

	protected String sectionStatus(UUID section) {
		return this.jdbc.queryForObject("select status from tutoring_group_sections where id = ?", String.class, section);
	}

	protected void awaitEnrolment(UUID enrolment, String status) {
		await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(enrolmentStatus(enrolment)).isEqualTo(status));
	}

	protected long groupLedger(UUID enrolment, UUID session, String type) {
		Long n = this.jdbc.queryForObject("""
				select coalesce(sum(amount_minor), 0) from tutor_wallet_entries where group_enrolment_id = ? and group_session_id = ? and entry_type = ?""",
				Long.class, enrolment, session, type);
		return (n != null) ? n : 0;
	}

	protected long refunded(UUID enrolment) {
		Long n = this.jdbc.queryForObject("select coalesce(sum(amount_minor), 0) from tutoring_refunds where group_enrolment_id = ?", Long.class, enrolment);
		return (n != null) ? n : 0;
	}

	/** A verified presence interval of the seat of {@code userId} in the session's room (what a provider notice would write). */
	protected void presentInSession(UUID session, UUID userId, Instant from, Instant to) {
		UUID seat = this.jdbc.queryForObject("""
				select s.id from classroom_seats s join classroom_rooms r on r.id = s.room_id
				 where r.owner_type = 'GROUP_SESSION' and r.owner_id = ? and s.subject_user_id = ? limit 1""", UUID.class, session, userId);
		this.jdbc.update("insert into classroom_presence (id, seat_id, peer_id, joined_at, left_at, source) values (?, ?, ?, ?, ?, 'WEBHOOK')", Ids.newId(), seat,
				"peer-" + Ids.newId().toString().substring(0, 8), Timestamp.from(from), Timestamp.from(to));
	}

	protected void reconciledSession(UUID session) {
		this.jdbc.update("update classroom_rooms set reconciled_at = now() where owner_type = 'GROUP_SESSION' and owner_id = ?", session);
	}

	protected org.springframework.mock.web.MockHttpServletResponse joinSession(Persona who, UUID session, boolean observe) throws Exception {
		return perform(HttpMethod.POST, SESSIONS + "/" + session + "/join", who, map("observe", observe)).andReturn().getResponse();
	}

}
