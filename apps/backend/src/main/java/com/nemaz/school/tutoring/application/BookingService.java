package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.JoinTicket;
import com.nemaz.school.classroom.MediaFormat;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutoring.application.BookingModels.BookingCreateRequest;
import com.nemaz.school.tutoring.application.BookingModels.BookingHeldView;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingModels.CancellationView;
import com.nemaz.school.tutoring.application.BookingModels.DisputeReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeRequest;
import com.nemaz.school.tutoring.application.BookingModels.DisputeView;
import com.nemaz.school.tutoring.application.BookingModels.FamilyBookingView;
import com.nemaz.school.tutoring.application.BookingModels.FamilyCapabilities;
import com.nemaz.school.tutoring.application.BookingModels.JoinTicketView;
import com.nemaz.school.tutoring.application.BookingModels.LearnerRef;
import com.nemaz.school.tutoring.application.BookingModels.LessonLearner;
import com.nemaz.school.tutoring.application.BookingModels.LessonReceiptView;
import com.nemaz.school.tutoring.application.BookingModels.RefundStatus;
import com.nemaz.school.tutoring.application.BookingModels.RefundView;
import com.nemaz.school.tutoring.application.BookingModels.TutorCapabilities;
import com.nemaz.school.tutoring.application.BookingModels.TutorLessonView;
import com.nemaz.school.tutoring.application.BookingModels.TutorRef;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.LessonOffers;
import com.nemaz.school.tutors.LessonOffers.Offer;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorListingStatus;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.context.MessageSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Individual online lessons from the family's and the tutor's side (M46, docs/Tutor_Marketplace.md 4.3, 5, 6.3, 7.2). Rules every change
 * keeps (module README):
 * <ul>
 * <li><b>A hold</b> is made only by a verified adult of a country where the marketplace and its payments are on, for one of their own
 * learners (a linked child through a live link that allows booking and paying), with a tutor in the directory of the adult's country, an
 * ACTIVE online service priced at the length, a start the service's slots offer, and the minors rule (a learner under 18 needs a service
 * open to children and a tutor who passes {@link TutorSafeguardingChecks#mayTeachMinors}). The tutor's time and the learner's time are
 * taken by <b>the database's exclusion constraints</b>: a clash is 409 {@code tutoring.slot_taken} / {@code tutoring.learner_busy},
 * never a check that could race. Holds per adult and hour and live holds per adult are limited (fail closed).</li>
 * <li><b>Cancelling</b>: the family until {@code tutoring.cancel_free_hours} before the start (instants, so daylight saving changes
 * nothing), with a full refund; later only the tutor can cancel (always allowed, full refund, counted on the tutor); the platform cancels
 * through its own endpoint. A hold is not cancelled: it runs out.</li>
 * <li><b>Joining</b> (the token is returned once, {@code no-store}): the tutor as HOST, the booking adult as the LEARNER seat named with
 * the learner's first name, or as an OBSERVER; the classroom asks {@link BookingClassroomPolicy} again and applies the window. The first
 * join moves CONFIRMED to IN_PROGRESS.</li>
 * <li><b>Disputes</b>: the booking adult, a COMPLETED lesson, inside the earnings hold; a reason code and an optional note (only in its
 * table, read by platform operations).</li>
 * <li>A booking the caller is not part of is 404 {@code tutoring.booking_not_found}; a student's or managed account is 404
 * {@code tutoring.not_found} everywhere. Audit rows carry ids and codes, never a name or the note.</li>
 * </ul>
 */
@Service
@Transactional
public class BookingService {

	private static final String RATE_CODE = "tutoring.rate_limited";

	private static final int READS_PER_HOUR = 600;

	private static final int WRITES_PER_HOUR = 60;

	private static final int NOTE_MAX = 1000;

	private static final int NAME_MAX = 40;

	private final JdbcClient jdbc;

	private final BookingStore store;

	private final LessonLifecycle lifecycle;

	private final LessonSettings settings;

	private final LearnerService learners;

	private final AdultConfirmation adults;

	private final UserDirectory users;

	private final CountryResolver countries;

	private final LessonOffers offers;

	private final TutorListingStatus listings;

	private final TutorSafeguardingChecks safeguarding;

	private final TutorContacts tutors;

	private final Classroom classroom;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final LessonBasis basis;

	private final FamilyNotice familyNotice;

	private final LessonReviewService reviews;

	BookingService(JdbcClient jdbc, BookingStore store, LessonLifecycle lifecycle, LessonSettings settings, LearnerService learners, AdultConfirmation adults,
			UserDirectory users, CountryResolver countries, LessonOffers offers, TutorListingStatus listings, TutorSafeguardingChecks safeguarding,
			TutorContacts tutors, Classroom classroom, RateLimiter limiter, AuditLog audit, MessageSource messages, TransactionTemplate tx, Clock clock,
			LessonBasis basis, FamilyNotice familyNotice, LessonReviewService reviews) {
		this.reviews = reviews;
		this.basis = basis;
		this.familyNotice = familyNotice;
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.settings = settings;
		this.learners = learners;
		this.adults = adults;
		this.users = users;
		this.countries = countries;
		this.offers = offers;
		this.listings = listings;
		this.safeguarding = safeguarding;
		this.tutors = tutors;
		this.classroom = classroom;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
		this.tx = tx;
		this.clock = clock;
	}

	// --- who -----------------------------------------------------------------------------------------

	/** A student's or managed account learns nothing about the marketplace: 404 first. */
	private void requireNotChild(CurrentUser user) {
		if (this.adults.isChildAccount(user.userId())) {
			throw ApiException.notFound("tutoring.not_found");
		}
	}

	private String homeCountry(UUID userId) {
		String home = Optional.ofNullable(this.users.preferences(List.of(userId)).get(userId)).map(UserDirectory.UserPreferences::homeCountryCode).orElse(null);
		return this.countries.forUser(home).code();
	}

	/** The booking adult's country after the learners' checks: not a child (404), the marketplace on (403), a verified adult (403). */
	private String requireBookingAdult(CurrentUser user) {
		requireNotChild(user);
		String country = homeCountry(user.userId());
		if (!this.settings.enabled(country)) {
			throw ApiException.forbidden("tutoring.disabled");
		}
		if (!this.adults.isVerifiedAdult(user.userId())) {
			throw ApiException.forbidden("tutoring.not_available");
		}
		return country;
	}

	private void limitWrites(CurrentUser user) {
		this.limiter.consume("tutoring-booking-write", user.userId().toString(), WRITES_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private void limitReads(CurrentUser user) {
		this.limiter.consume("tutoring-booking-read", user.userId().toString(), READS_PER_HOUR, Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	/**
	 * A booking the caller is part of: as the booking adult, or as the tutor of a <b>paid</b> lesson (an unpaid hold is nothing to the
	 * tutor); anything else is 404.
	 */
	private Booking part(CurrentUser user, UUID bookingId, boolean lock) {
		return this.store.find(bookingId, lock)
			.filter((b) -> user.userId().equals(b.bookedBy()) || (user.userId().equals(b.tutorId()) && b.confirmedAt() != null))
			.orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
	}

	/** A booking of which the caller is the booking adult; anything else is 404. */
	private Booking booked(CurrentUser user, UUID bookingId, boolean lock) {
		return this.store.find(bookingId, lock)
			.filter((b) -> user.userId().equals(b.bookedBy()))
			.orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
	}

	/** A paid lesson of which the caller is the tutor; anything else is 404. */
	private Booking taught(CurrentUser user, UUID bookingId, boolean lock) {
		return this.store.find(bookingId, lock)
			.filter((b) -> user.userId().equals(b.tutorId()) && b.confirmedAt() != null)
			.orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
	}

	// --- holding a slot ------------------------------------------------------------------------------

	public BookingHeldView hold(CurrentUser user, BookingCreateRequest r) {
		String country = requireBookingAdult(user);
		// the family notice of the video provider (docs 7.2 rule 8), accepted for the version in force in the country (the tutor's: a
		// family books only tutors of its own country)
		this.familyNotice.requireAccepted(user.userId(), country);
		UUID owner = user.userId();
		this.limiter.consume("tutoring-hold-user", owner.toString(), this.settings.holdsPerHour(), Duration.ofHours(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		int duration = r.durationMinutes();
		LearnerView learner = this.learners.usable(owner, r.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
		// the tutor as the directory shows them to this adult: visible now, in the adult's own country
		Offer offer = this.offers.offer(r.tutorId(), r.serviceId(), duration)
			.filter((o) -> o.countryCode().equals(country) && this.listings.isContactable(o.tutorId()))
			.orElseThrow(() -> ApiException.notFound("tutor.service_not_found"));
		if (!"ONLINE".equals(offer.deliveryMode()) || offer.priceMinor() <= 0) {
			throw ApiException.unprocessable("tutoring.service_not_bookable");
		}
		if (!this.settings.paymentsEnabled(offer.countryCode())) {
			throw ApiException.conflict("tutoring.payments_disabled");
		}
		if (owner.equals(offer.tutorId())) {
			throw ApiException.unprocessable("tutoring.learner_not_eligible");
		}
		// the minors rule (D58): a child learns only from a tutor who passed the checks for minors, in a service open to children
		if (learner.minor()) {
			if (!offer.openToChildren() || !this.safeguarding.mayTeachMinors(offer.tutorId())) {
				throw ApiException.unprocessable("tutoring.learner_not_eligible");
			}
		}
		else if (!offer.openToAdults()) {
			throw ApiException.unprocessable("tutoring.learner_not_eligible");
		}
		Instant start = r.startsAt();
		if (!this.offers.offersStart(offer.tutorId(), offer.serviceId(), duration, start)) {
			throw ApiException.unprocessable("tutoring.slot_not_offered");
		}
		Instant now = this.clock.instant();
		// one adult's holds change one at a time, so the limit on live holds cannot be passed by two calls together
		this.jdbc.sql("select id from users where id = :id for no key update").param("id", owner).query(UUID.class).optional();
		// M47: group holds count too (one limit of unpaid holds per adult)
		long live = this.jdbc.sql("""
				select (select count(*) from tutoring_bookings where booked_by = :o and status = 'HELD' and hold_expires_at > :now)
				     + (select count(*) from tutoring_group_enrolments where booked_by = :o and status = 'HELD' and hold_expires_at > :now)""")
			.param("o", owner)
			.param("now", BookingStore.ts(now))
			.query(Long.class)
			.single();
		if (live >= this.settings.maxLiveHolds()) {
			throw ApiException.conflict("tutoring.too_many_holds");
		}
		// holds of this tutor and learner that ran out stop counting now, not at the job's next run
		this.store.expireHolds(now, offer.tutorId(), null, 100);
		this.store.expireHolds(now, null, learner.id(), 100);
		UUID id = Ids.newId();
		Instant holdEnds = now.plus(Duration.ofMinutes(this.settings.holdMinutes()));
		if (holdEnds.isAfter(start)) {
			holdEnds = start;
		}
		Instant end = start.plus(Duration.ofMinutes(duration));
		Duration buffer = Duration.ofMinutes(offer.bufferMinutes());
		try {
			this.store.insertBlock(id, offer.tutorId(), start.minus(buffer), end.plus(buffer), holdEnds);
			this.store.insertHold(id, learner.id(), owner, offer.tutorId(), offer.serviceId(), offer.mediaFormat(), start, duration, offer.timeZone(),
					offer.bufferMinutes(), offer.priceMinor(), offer.currencyCode(), offer.countryCode(), holdEnds, now);
		}
		catch (DataAccessException ex) {
			String constraint = BookingStore.exclusionViolated(ex);
			if (BookingStore.TUTOR_OVERLAP.equals(constraint)) {
				throw ApiException.conflict("tutoring.slot_taken");
			}
			if (BookingStore.LEARNER_OVERLAP.equals(constraint)) {
				throw ApiException.conflict("tutoring.learner_busy");
			}
			if (BookingStore.deadlock(ex)) {
				// two writers took each other's time at the same instant: the database aborted this one, exactly as if the constraint had refused it
				throw ApiException.conflict("tutoring.slot_taken");
			}
			throw ex;
		}
		this.audit.record(AuditEntry.of("tutoring.booking.hold", AuditOutcome.SUCCESS)
			.target("tutoring_booking", id)
			.metadata("tutor", offer.tutorId().toString())
			.metadata("service", offer.serviceId().toString())
			.metadata("learnerKind", learner.kind().name())
			.metadata("durationMinutes", duration));
		return new BookingHeldView(id, BookingStatus.HELD, learner.id(), offer.tutorId(), offer.serviceId(), offer.mediaFormat(), start, end, offer.timeZone(),
				duration, offer.priceMinor(), offer.currencyCode(), holdEnds, LessonPayments.PAYABLE_TYPE, id, LessonReferences.booking(id));
	}

	// --- cancelling ----------------------------------------------------------------------------------

	/**
	 * The booking adult cancels a CONFIRMED lesson up to {@code tutoring.cancel_free_hours} before it (409
	 * {@code tutoring.cancel_window_passed} later): a full refund. A family's reason codes only (400 {@code tutoring.cancel_reason_invalid}).
	 */
	public FamilyBookingView cancel(CurrentUser user, UUID bookingId, CancelReason reason) {
		requireNotChild(user);
		if (!reason.allowedFor("FAMILY")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		limitWrites(user);
		Booking b = booked(user, bookingId, true);
		Instant now = this.clock.instant();
		if (b.status() == BookingStatus.IN_PROGRESS) {
			throw ApiException.conflict("tutoring.cancel_window_passed");
		}
		if (b.status() != BookingStatus.CONFIRMED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		if (now.isAfter(freeUntil(b))) {
			throw ApiException.conflict("tutoring.cancel_window_passed");
		}
		this.lifecycle.cancel(b, "FAMILY", user.userId(), reason, now);
		return familyView(this.store.find(bookingId, false).orElseThrow(), now);
	}

	/**
	 * The tutor cancels a paid lesson, running or not, at any time: a full refund to the family, counted on the tutor. A tutor's reason
	 * codes only. Answers the tutor's view.
	 */
	public TutorLessonView cancelAsTutor(CurrentUser user, UUID bookingId, CancelReason reason) {
		requireNotChild(user);
		if (!reason.allowedFor("TUTOR")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		limitWrites(user);
		Booking b = taught(user, bookingId, true);
		Instant now = this.clock.instant();
		if (b.status() != BookingStatus.CONFIRMED && b.status() != BookingStatus.IN_PROGRESS) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		this.lifecycle.cancel(b, "TUTOR", user.userId(), reason, now);
		return tutorView(this.store.find(bookingId, false).orElseThrow(), now);
	}

	// --- joining -------------------------------------------------------------------------------------

	/**
	 * A seat in the lesson's classroom (runs outside a transaction: the classroom calls the provider). The tutor is the HOST; the booking
	 * adult takes the LEARNER seat (named with the learner's first name) or, with {@code observe}, an OBSERVER seat.
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public JoinTicketView join(CurrentUser user, UUID bookingId, boolean observe) {
		requireNotChild(user);
		Booking b = part(user, bookingId, false);
		if (b.status() != BookingStatus.CONFIRMED && b.status() != BookingStatus.IN_PROGRESS) {
			throw ApiException.conflict("tutoring.not_joinable");
		}
		// whoever joins: the learner may still take part (usable, and for a child the minors rule); the classroom's policy asks again
		LearnerView learnerNow = this.basis.learner(b).orElseThrow(() -> ApiException.conflict("tutoring.learner_unavailable"));
		if (!this.basis.minorsRule(b, learnerNow)) {
			throw ApiException.conflict("tutoring.not_joinable");
		}
		SeatRole role;
		String name;
		if (user.userId().equals(b.tutorId())) {
			role = SeatRole.HOST;
			name = displayName(this.tutors.displayName(b.tutorId()), "tutoring.classroom.tutor_name", user.userId());
		}
		else if (observe) {
			role = SeatRole.OBSERVER;
			name = displayName(null, "tutoring.classroom.observer_name", user.userId());
		}
		else {
			role = SeatRole.LEARNER;
			name = displayName(learnerNow.firstName(), "tutoring.classroom.learner_name", user.userId());
		}
		JoinTicket ticket = this.classroom.join(LessonLifecycle.OWNER_TYPE, b.id(),
				new com.nemaz.school.classroom.JoinRequest(role, user.userId(), name, MediaFormat.valueOf(b.mediaFormat()), b.startsAt(), b.endsAt(), b.tutorId()));
		// the first join starts the lesson, unless operations moved it while the seat was being made (see startLesson)
		startLesson(b.id(), b.startsAt());
		return new JoinTicketView(ticket.token(), ticket.expiresAt(), ticket.roomRef(), ticket.provider(), role.name(), b.mediaFormat(), ticket.hostRef());
	}

	/**
	 * The first join starts the lesson: CONFIRMED to IN_PROGRESS under the booking's lock, but only when its start is still the one the join
	 * began with. If operations moved the lesson meanwhile (a move is refused from the moment joining opens, so this is a window of
	 * milliseconds), the seat that was just made belongs to a time that no longer holds: the room is revoked and the join is 409
	 * {@code tutoring.reschedule_started} (the lesson then needs operations, who see the revoked room; a room is never reopened). Public
	 * for the module's tests only; called by {@link #join} and nothing else.
	 */
	public void startLesson(UUID bookingId, Instant joinedWithStart) {
		Boolean moved = this.tx.execute((status) -> {
			Booking current = this.store.find(bookingId, true).orElse(null);
			if (current == null || current.status() != BookingStatus.CONFIRMED) {
				return false;
			}
			if (!current.startsAt().equals(joinedWithStart)) {
				return true;
			}
			Instant now = this.clock.instant();
			this.store.move(current, BookingStatus.IN_PROGRESS, now, "started_at = :at", "at", now);
			return false;
		});
		if (Boolean.TRUE.equals(moved)) {
			this.classroom.revokeAll(LessonLifecycle.OWNER_TYPE, bookingId);
			throw ApiException.conflict("tutoring.reschedule_started");
		}
	}

	/** A name the provider may show: the given one (at most 40 characters), else the localized label of the key. */
	private String displayName(String preferred, String fallbackKey, UUID viewer) {
		String name = (preferred == null) ? "" : PlainText.clean(preferred);
		if (name.isBlank()) {
			String language = Optional.ofNullable(this.users.preferences(List.of(viewer)).get(viewer))
				.map(UserDirectory.UserPreferences::languageCode)
				.orElse(null);
			Locale locale = (language == null) ? Locale.ENGLISH : Locale.forLanguageTag(language);
			name = this.messages.getMessage(fallbackKey, null, fallbackKey, locale);
		}
		int[] points = name.codePoints().limit(NAME_MAX).toArray();
		return new String(points, 0, points.length).strip();
	}

	// --- disputes ------------------------------------------------------------------------------------

	/** The booking adult disputes a COMPLETED lesson inside the earnings hold; platform operations decide. */
	public FamilyBookingView dispute(CurrentUser user, UUID bookingId, DisputeRequest r) {
		requireNotChild(user);
		limitWrites(user);
		Booking b = booked(user, bookingId, true);
		Instant now = this.clock.instant();
		if (b.status() != BookingStatus.COMPLETED) {
			throw ApiException.conflict("tutoring.not_disputable");
		}
		boolean before = this.jdbc.sql("select exists (select 1 from tutoring_disputes where booking_id = :b)").param("b", b.id()).query(Boolean.class).single();
		if (before) {
			throw ApiException.conflict("tutoring.already_disputed");
		}
		if (!now.isBefore(disputeUntil(b)) || released(b.id())) {
			throw ApiException.conflict("tutoring.dispute_window_passed");
		}
		String note = null;
		if (r.note() != null) {
			note = PlainText.clean(r.note());
			if (PlainText.length(note) > NOTE_MAX) {
				throw ApiException.badRequest("tutoring.dispute_invalid");
			}
			if (note.isBlank()) {
				note = null;
			}
		}
		this.jdbc.sql("insert into tutoring_disputes (booking_id, opened_by, reason_code, note, opened_at) values (:b, :by, :r, :n, :now)")
			.param("b", b.id())
			.param("by", user.userId())
			.param("r", r.reasonCode().name())
			.param("n", note)
			.param("now", BookingStore.ts(now))
			.update();
		this.store.move(b, BookingStatus.DISPUTED, now, null);
		this.audit.record(AuditEntry.of("tutoring.booking.dispute", AuditOutcome.SUCCESS)
			.target("tutoring_booking", b.id())
			.metadata("reason", r.reasonCode().name())
			.metadata("withNote", note != null));
		return familyView(this.store.find(bookingId, false).orElseThrow(), now);
	}

	Instant disputeUntil(Booking b) {
		return (b.completedAt() == null) ? null : b.completedAt().plus(Duration.ofDays(this.settings.earningsHoldDays()));
	}

	private boolean released(UUID bookingId) {
		return this.jdbc.sql("select exists (select 1 from tutor_wallet_entries where booking_id = :b and entry_type = 'EARNING_RELEASED')")
			.param("b", bookingId)
			.query(Boolean.class)
			.single();
	}

	// --- reading: the family -------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<FamilyBookingView> familyList(CurrentUser user, boolean upcoming, UUID learnerId, String cursor, Integer limit) {
		requireNotChild(user);
		limitReads(user);
		Instant now = this.clock.instant();
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("u", user.userId());
		params.put("now", BookingStore.ts(now));
		params.put("n", n + 1);
		params.put("l", learnerId);
		String where = "where b.booked_by = :u and (cast(:l as uuid) is null or b.learner_id = :l) and "
				+ (upcoming ? LIVE_NOW : "not " + LIVE_NOW);
		where += keyset(cursor, upcoming, params);
		where += upcoming ? " order by b.starts_at, b.id limit :n" : " order by b.starts_at desc, b.id desc limit :n";
		List<FamilyBookingView> rows = this.store.list(where, params).stream().map((b) -> familyView(b, now)).toList();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.startsAt().toString(), v.id().toString()));
	}

	/** Still ahead or running (a hold only while it has not run out). */
	private static final String LIVE_NOW = "(b.status in ('CONFIRMED', 'IN_PROGRESS') or (b.status = 'HELD' and b.hold_expires_at > :now))";

	private static String keyset(String cursor, boolean ascending, Map<String, Object> params) {
		if (cursor == null || cursor.isBlank()) {
			return "";
		}
		List<String> parts = Cursors.decode(cursor, 2);
		try {
			params.put("cAt", BookingStore.ts(Instant.parse(parts.get(0))));
			params.put("cId", UUID.fromString(parts.get(1)));
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
		return ascending ? " and (b.starts_at, b.id) > (:cAt, :cId)" : " and (b.starts_at, b.id) < (:cAt, :cId)";
	}

	@Transactional(readOnly = true)
	public FamilyBookingView familyGet(CurrentUser user, UUID bookingId) {
		requireNotChild(user);
		limitReads(user);
		Booking b = this.store.find(bookingId, false)
			.filter((x) -> user.userId().equals(x.bookedBy()))
			.orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		return familyView(b, this.clock.instant());
	}

	/**
	 * The receipt of a lesson the caller paid (M46b): the booking adult only (the tutor, anybody else and a booking that does not exist are
	 * the same 404), and only for a booking with a verified successful payment of its own (404 {@code tutoring.receipt_not_found}
	 * otherwise: a hold, a hold that ran out). The number and the booking reference are derived from ids ({@link LessonReferences}); a
	 * receipt stays readable after a cancellation or refund and says so through the booking's status and refund.
	 */
	@Transactional(readOnly = true)
	public LessonReceiptView receipt(CurrentUser user, UUID bookingId) {
		requireNotChild(user);
		limitReads(user);
		Booking b = booked(user, bookingId, false);
		record Paid(long amountMinor, String currencyCode, Instant paidAt, String providerCode, String providerReference) {
		}
		Paid paid = (b.paymentId() == null) ? null
				: this.jdbc.sql("""
						select amount_minor, currency_code, completed_at, provider_code, provider_reference from payments
						 where id = :p and payer_id = :u and status in ('SUCCEEDED', 'REVERSED') and completed_at is not null""")
					.param("p", b.paymentId())
					.param("u", user.userId())
					.query((rs, i) -> new Paid(rs.getLong("amount_minor"), rs.getString("currency_code").trim(), Rows.instant(rs, "completed_at"),
							rs.getString("provider_code"), rs.getString("provider_reference")))
					.optional()
					.orElse(null);
		if (paid == null) {
			throw ApiException.notFound("tutoring.receipt_not_found");
		}
		return new LessonReceiptView(b.id(), LessonReferences.booking(b.id()), LessonReferences.receipt(b.paymentId()),
				new TutorRef(b.tutorId(), this.tutors.displayName(b.tutorId())), b.startsAt(), b.endsAt(), b.timeZone(), b.durationMinutes(), b.mediaFormat(),
				paid.amountMinor(), paid.currencyCode(), paid.paidAt(), paid.providerCode(), paid.providerReference(), b.status(), refund(b));
	}

	/** The last instant of the family's free cancellation (the stored value, which a move by operations never shortens). */
	private Instant freeUntil(Booking b) {
		return LessonMoney.cancelFreeUntil(b.freeCancelUntil(), b.startsAt(), this.settings.cancelFreeHours(b.countryCode()));
	}

	FamilyBookingView familyView(Booking b, Instant now) {
		LearnerRef learner = new LearnerRef(b.learnerId(),
				this.learners.usable(b.bookedBy(), b.learnerId()).map(LearnerView::firstName).orElse(null));
		TutorRef tutor = new TutorRef(b.tutorId(), this.tutors.displayName(b.tutorId()));
		Instant joinOpens = b.startsAt().minus(Duration.ofMinutes(this.settings.joinOpensMinutes()));
		boolean joinable = (b.status() == BookingStatus.CONFIRMED || b.status() == BookingStatus.IN_PROGRESS) && !now.isBefore(joinOpens)
				&& now.isBefore(b.endsAt());
		Instant freeUntil = freeUntil(b);
		boolean canCancel = b.status() == BookingStatus.CONFIRMED && !now.isAfter(freeUntil);
		Instant disputeUntil = disputeUntil(b);
		boolean canDispute = b.status() == BookingStatus.COMPLETED && disputeUntil != null && now.isBefore(disputeUntil) && !released(b.id())
				&& dispute(b.id()) == null;
		boolean canPay = b.status() == BookingStatus.HELD && b.holdExpiresAt().isAfter(now);
		// the observer seat is the same window as the learner's, and what the join checks first: the learner may still take part (the adult
		// is the caller, who may be anything but a child account); asked only inside the window, so lists stay cheap
		boolean canObserve = joinable && this.basis.learnerMayTakePart(b) && this.adults.isVerifiedAdult(b.bookedBy());
		FamilyCapabilities caps = new FamilyCapabilities(canPay, canCancel, (b.status() == BookingStatus.CONFIRMED) ? freeUntil : null, joinable, joinOpens,
				canDispute, (b.status() == BookingStatus.COMPLETED || b.status() == BookingStatus.DISPUTED) ? disputeUntil : null, canObserve);
		return new FamilyBookingView(b.id(), b.status(), learner, tutor, b.serviceId(), "ONLINE", b.mediaFormat(), b.startsAt(), b.endsAt(), b.timeZone(),
				b.durationMinutes(), b.priceMinor(), b.currencyCode(), (b.status() == BookingStatus.HELD) ? b.holdExpiresAt() : null,
				LessonPayments.PAYABLE_TYPE, b.id(), b.paymentId(), cancellation(b), refund(b), dispute(b.id()), caps, LessonReferences.booking(b.id()), this.reviews.stateOf(b, now));
	}

	static CancellationView cancellation(Booking b) {
		return (b.cancelledAt() == null) ? null : new CancellationView(b.cancelledByRole(), b.cancelReason(), b.cancelledAt());
	}

	/** The refund of the booking's own payment, else the latest of the booking (a second payment's). */
	RefundView refund(Booking b) {
		return this.jdbc.sql("""
				select id, amount_minor, currency_code, status, reason_code, requested_at, recorded_at from tutoring_refunds where booking_id = :b
				 order by (payment_id = :p) desc nulls last, requested_at desc, id desc limit 1""")
			.param("b", b.id())
			.param("p", b.paymentId())
			.query((rs, i) -> new RefundView(Rows.uuid(rs, "id"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					RefundStatus.valueOf(rs.getString("status")), rs.getString("reason_code"), Rows.instant(rs, "requested_at"), Rows.instant(rs, "recorded_at")))
			.optional()
			.orElse(null);
	}

	private DisputeView dispute(UUID bookingId) {
		return this.jdbc.sql("select reason_code, status, outcome, opened_at, decided_at from tutoring_disputes where booking_id = :b")
			.param("b", bookingId)
			.query((rs, i) -> new DisputeView(DisputeReason.valueOf(rs.getString("reason_code")), rs.getString("status"), rs.getString("outcome"),
					Rows.instant(rs, "opened_at"), Rows.instant(rs, "decided_at")))
			.optional()
			.orElse(null);
	}

	// --- reading: the tutor --------------------------------------------------------------------------

	private void requireTutor(CurrentUser user) {
		requireNotChild(user);
		if (!this.tutors.isTutor(user.userId())) {
			throw ApiException.notFound("tutor.profile_not_found");
		}
		limitReads(user);
	}

	/** A tutor's lessons are the paid ones: an unpaid hold or one that ran out is nothing to the tutor. */
	private static final String TUTOR_SEES = "b.confirmed_at is not null";

	@Transactional(readOnly = true)
	public CursorPage<TutorLessonView> tutorList(CurrentUser user, boolean upcoming, String cursor, Integer limit) {
		requireTutor(user);
		Instant now = this.clock.instant();
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("u", user.userId());
		params.put("now", BookingStore.ts(now));
		params.put("n", n + 1);
		String where = "where b.tutor_id = :u and " + TUTOR_SEES + " and " + (upcoming ? "" : "not ") + "(b.status in ('CONFIRMED', 'IN_PROGRESS'))";
		where += keyset(cursor, upcoming, params);
		where += upcoming ? " order by b.starts_at, b.id limit :n" : " order by b.starts_at desc, b.id desc limit :n";
		List<TutorLessonView> rows = this.store.list(where, params).stream().map((b) -> tutorView(b, now)).toList();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.startsAt().toString(), v.id().toString()));
	}

	@Transactional(readOnly = true)
	public TutorLessonView tutorGet(CurrentUser user, UUID bookingId) {
		requireTutor(user);
		Booking b = this.store.find(bookingId, false)
			.filter((x) -> user.userId().equals(x.tutorId()) && x.confirmedAt() != null)
			.orElseThrow(() -> ApiException.notFound("tutoring.booking_not_found"));
		return tutorView(b, this.clock.instant());
	}

	TutorLessonView tutorView(Booking b, Instant now) {
		LessonLearner learner = this.learners.usable(b.bookedBy(), b.learnerId())
			.map((l) -> new LessonLearner(l.firstName(), BookingModels.AgeBand.of(l.ageYears(), l.minor()), l.grade(), l.gradeLabel()))
			.orElse(null);
		Instant joinOpens = b.startsAt().minus(Duration.ofMinutes(this.settings.joinOpensMinutes()));
		boolean live = b.status() == BookingStatus.CONFIRMED || b.status() == BookingStatus.IN_PROGRESS;
		boolean joinable = live && !now.isBefore(joinOpens) && now.isBefore(b.endsAt());
		return new TutorLessonView(b.id(), b.status(), learner, b.serviceId(), b.mediaFormat(), b.startsAt(), b.endsAt(), b.timeZone(), b.durationMinutes(),
				b.priceMinor(), b.currencyCode(), cancellation(b), new TutorCapabilities(joinable, joinOpens, live), LessonReferences.booking(b.id()));
	}

}
