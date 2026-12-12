package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.JoinRequest;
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
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingModels.JoinTicketView;
import com.nemaz.school.tutoring.application.BookingModels.LearnerRef;
import com.nemaz.school.tutoring.application.BookingModels.RefundStatus;
import com.nemaz.school.tutoring.application.BookingModels.RefundView;
import com.nemaz.school.tutoring.application.BookingModels.TutorRef;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentCapabilities;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentHeldView;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.FamilyEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.FamilySessionView;
import com.nemaz.school.tutoring.application.GroupModels.GroupReceiptView;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.GroupClass;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorListingStatus;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.context.MessageSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enrolling in group classes (M47, docs/Tutor_Marketplace.md 4.4, 5, 6.3, 7.2; D61), from the family's side, and joining a group session
 * from both sides. Rules every change keeps:
 * <ul>
 * <li><b>A hold</b> (an {@code Idempotency-Key}; the answer carries ids and money only) is made by a verified adult whose marketplace, group
 * classes and payments are on, who accepted the family notice, for one of their own learners (a linked child through a live link that
 * allows booking and paying), in a weekly time of a PUBLISHED class of a tutor in the directory of the adult's country, before the time's
 * enrolment deadline and first session, under the minors rule (a child needs a class open to children and a tutor who passes the checks
 * for minors; an adult a class open to adults). Places are counted <b>under the section's row lock</b>: held and paid places below the
 * maximum, or 409 {@code tutoring.section_full}; the learner's times are the learner blocks' exclusion constraint (409
 * {@code tutoring.learner_busy}), one live place per learner and time the unique index (409 {@code tutoring.already_enrolled}). Holds per
 * hour and live holds per adult are the lessons' limits (individual holds and group holds together).</li>
 * <li><b>The whole time is paid at once</b>: price per session x sessions, snapshot at the hold (D61; no automatic charging).</li>
 * <li><b>A family cancels</b> a paid enrolment: the sessions starting at least {@code tutoring.cancel_free_hours} later are refunded, the
 * earlier ones stay paid (409 {@code tutoring.cancel_window_passed} when nothing would come back). A hold is not cancelled: it runs out.</li>
 * <li><b>Joining</b> (no-store, never idempotent): the tutor as HOST (only while every learner of the session may still be taught by them),
 * the booking adult of an enrolment that paid for the session as the LEARNER seat named with the learners' first names (one seat per adult
 * and room) or as an OBSERVER; the classroom asks {@link GroupClassroomPolicy} again and applies the window. Inside the provider's room
 * participants see each other's display names: first names only, never a surname, a family or a contact.</li>
 * <li>An enrolment or session the caller is not part of is 404; a student's or managed account is 404 {@code tutoring.not_found}. Audit rows
 * carry ids and codes, never a name.</li>
 * </ul>
 */
@Service
@Transactional
public class GroupEnrolmentService {

	private static final int NAME_MAX = 40;

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final GroupAudience audience;

	private final LessonSettings settings;

	private final LearnerService learners;

	private final FamilyNotice familyNotice;

	private final TutorListingStatus listings;

	private final TutorSafeguardingChecks safeguarding;

	private final TutorContacts tutors;

	private final Classroom classroom;

	private final UserDirectory users;

	private final MessageSource messages;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	private final GroupParticipation participation;

	private final GroupBasis basis;

	private final LessonReviewService reviews;

	GroupEnrolmentService(JdbcClient jdbc, GroupStore store, GroupLifecycle lifecycle, GroupAudience audience, LessonSettings settings,
			LearnerService learners, FamilyNotice familyNotice, TutorListingStatus listings, TutorSafeguardingChecks safeguarding, TutorContacts tutors,
			Classroom classroom, UserDirectory users, MessageSource messages, RateLimiter limiter, AuditLog audit, Clock clock,
			GroupParticipation participation, GroupBasis basis, LessonReviewService reviews) {
		this.reviews = reviews;
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.audience = audience;
		this.participation = participation;
		this.basis = basis;
		this.settings = settings;
		this.learners = learners;
		this.familyNotice = familyNotice;
		this.listings = listings;
		this.safeguarding = safeguarding;
		this.tutors = tutors;
		this.classroom = classroom;
		this.users = users;
		this.messages = messages;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- holding a place -----------------------------------------------------------------------------

	public EnrolmentHeldView hold(CurrentUser user, EnrolmentCreateRequest r) {
		String country = this.audience.requireFamily(user);
		// a HOME time (M47d) is asked for with a request for a place, never held or paid: the same answer as for a time that does not exist,
		// before anything else is asked (the family notice is about money)
		if (this.store.findSection(r.sectionId(), false).filter(GroupStore.Section::home).isPresent()) {
			throw ApiException.notFound("tutoring.group_section_not_found");
		}
		this.familyNotice.requireAccepted(user.userId(), country);
		UUID owner = user.userId();
		this.limiter.consume("tutoring-hold-user", owner.toString(), this.settings.holdsPerHour(), Duration.ofHours(1), GroupAudience.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		LearnerView learner = this.learners.usable(owner, r.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
		Section listed = this.store.findSection(r.sectionId(), false).orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		GroupClass c = this.store.findClass(listed.classId(), false)
			.filter((x) -> x.status() == GroupModels.ClassStatus.PUBLISHED && x.countryCode().equals(country) && this.listings.isContactable(x.tutorId()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		// a HOME time (M47d) is asked for with a request for a place, never held or paid: the same answer as for a time that does not exist
		if (listed.status() == SectionStatus.DRAFT || listed.home() || c.home()) {
			throw ApiException.notFound("tutoring.group_section_not_found");
		}
		// the time's own age groups (copied from the class when it was published; D64: for children or for adults)
		if (!this.settings.paymentsEnabled(c.countryCode())) {
			throw ApiException.conflict("tutoring.payments_disabled");
		}
		if (owner.equals(c.tutorId())) {
			throw ApiException.unprocessable("tutoring.learner_not_eligible");
		}
		if (learner.minor() ? !(listed.openToChildren() && this.safeguarding.mayTeachMinors(c.tutorId())) : !listed.openToAdults()) {
			throw ApiException.unprocessable("tutoring.learner_not_eligible");
		}
		Instant now = this.clock.instant();
		// one adult's holds change one at a time (individual and group holds count together)
		this.jdbc.sql("select id from users where id = :id for no key update").param("id", owner).query(UUID.class).optional();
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
		// the places: counted under the section's row lock, so two families can never take the last place together
		Section s = this.store.findSection(listed.id(), true).orElseThrow();
		List<Session> sessions = this.store.sessions(s.id());
		if (!s.status().beforeStart() || !now.isBefore(s.enrolmentDeadline()) || sessions.isEmpty() || !sessions.get(0).startsAt().isAfter(now)) {
			throw ApiException.conflict("tutoring.enrolment_closed");
		}
		this.store.expireHolds(now, s.id(), 1000);
		if (this.store.seatsTaken(s.id(), now) >= s.maxLearners()) {
			throw ApiException.conflict("tutoring.section_full");
		}
		long amount = Math.multiplyExact(s.priceMinor(), (long) s.sessionCount());
		Instant holdEnds = now.plus(Duration.ofMinutes(this.settings.holdMinutes()));
		if (holdEnds.isAfter(s.enrolmentDeadline())) {
			holdEnds = s.enrolmentDeadline();
		}
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into tutoring_group_enrolments (id, section_id, learner_id, booked_by, tutor_id, amount_minor, currency_code, country_code,
					                                       sessions_paid, status, hold_expires_at, created_at, updated_at)
					values (:id, :s, :l, :by, :t, :a, :c, :country, :n, 'HELD', :hold, :now, :now)""")
				.param("id", id)
				.param("s", s.id())
				.param("l", learner.id())
				.param("by", owner)
				.param("t", s.tutorId())
				.param("a", amount)
				.param("c", s.currencyCode())
				.param("country", s.countryCode())
				.param("n", s.sessionCount())
				.param("hold", BookingStore.ts(holdEnds))
				.param("now", BookingStore.ts(now))
				.update();
			this.store.insertLearnerBlocks(id, learner.id(), sessions);
		}
		catch (DataAccessException ex) {
			if (GroupStore.duplicateSeat(ex)) {
				throw ApiException.conflict("tutoring.already_enrolled");
			}
			if (GroupStore.exclusionViolated(ex) != null || BookingStore.deadlock(ex)) {
				throw ApiException.conflict("tutoring.learner_busy");
			}
			throw ex;
		}
		this.audit.record(AuditEntry.of("tutoring.group_enrolment.hold", AuditOutcome.SUCCESS)
			.target("tutoring_group_enrolment", id)
			.metadata("section", s.id().toString())
			.metadata("tutor", s.tutorId().toString())
			.metadata("learnerKind", learner.kind().name()));
		return new EnrolmentHeldView(id, EnrolmentStatus.HELD, learner.id(), s.id(), s.classId(), s.priceMinor(), s.sessionCount(), amount, s.currencyCode(),
				holdEnds, GroupPayments.PAYABLE_TYPE, id, GroupReferences.enrolment(id));
	}

	// --- cancelling ----------------------------------------------------------------------------------

	/**
	 * The booking adult cancels a paid enrolment: the sessions that start at least {@code tutoring.cancel_free_hours} from now are refunded,
	 * the others stay paid to the tutor. 409 {@code tutoring.cancel_window_passed} when nothing would come back.
	 */
	public FamilyEnrolmentView cancel(CurrentUser user, UUID enrolmentId, CancelReason reason) {
		this.audience.requireNotChild(user);
		if (!reason.allowedFor("FAMILY")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		this.audience.limitWrites(user);
		Enrolment peek = booked(user, enrolmentId);
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Enrolment e = this.store.findEnrolment(enrolmentId, true).orElseThrow();
		if (e.status() != EnrolmentStatus.CONFIRMED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		List<Instant> starts = this.store.sessions(s.id()).stream().map(Session::startsAt).toList();
		int kept = GroupMoney.keptOnFamilyCancel(now, starts, this.settings.cancelFreeHours(e.countryCode()));
		if (kept >= e.sessionsPaid()) {
			throw ApiException.conflict("tutoring.cancel_window_passed");
		}
		this.lifecycle.cancelEnrolment(s, e, kept, "FAMILY", user.userId(), reason, now, true);
		return familyView(this.store.findEnrolment(enrolmentId, false).orElseThrow(), now);
	}

	private Enrolment booked(CurrentUser user, UUID enrolmentId) {
		return this.store.findEnrolment(enrolmentId, false)
			.filter((e) -> user.userId().equals(e.bookedBy()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_enrolment_not_found"));
	}

	// --- reading -------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<FamilyEnrolmentView> list(CurrentUser user, boolean upcoming, String cursor, Integer limit) {
		this.audience.requireNotChild(user);
		this.audience.limitReads(user);
		Instant now = this.clock.instant();
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("u", user.userId());
		params.put("now", BookingStore.ts(now));
		params.put("n", n + 1);
		String live = "(e.status = 'CONFIRMED' or (e.status = 'HELD' and e.hold_expires_at > :now))";
		StringBuilder where = new StringBuilder("where e.booked_by = :u and " + (upcoming ? live : "not " + live));
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("cAt", BookingStore.ts(Instant.parse(parts.get(0))));
				params.put("cId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			where.append(" and (e.created_at, e.id) < (:cAt, :cId)");
		}
		where.append(" order by e.created_at desc, e.id desc limit :n");
		List<Enrolment> rows = this.store.enrolments(where.toString(), params);
		SessionFacts facts = sessionFacts(rows.stream().map(Enrolment::id).toList());
		List<FamilyEnrolmentView> views = rows.stream().map((e) -> familyView(e, now, facts)).toList();
		List<Enrolment> keys = new ArrayList<>(rows);
		return CursorPage.fromOverfetch(views, n, (v) -> {
			Enrolment e = keys.stream().filter((x) -> x.id().equals(v.id())).findFirst().orElseThrow();
			return Cursors.encode(e.createdAt().toString(), e.id().toString());
		});
	}

	@Transactional(readOnly = true)
	public FamilyEnrolmentView get(CurrentUser user, UUID enrolmentId) {
		this.audience.requireNotChild(user);
		this.audience.limitReads(user);
		return familyView(booked(user, enrolmentId), this.clock.instant());
	}

	FamilyEnrolmentView familyView(Enrolment e, Instant now) {
		return familyView(e, now, null);
	}

	/** M47c: what became of each session's share of some enrolments: refunded and released sessions, and the family's disputes (ids only). */
	record SessionFacts(Map<UUID, Set<UUID>> refunded, Map<UUID, Set<UUID>> released, Map<UUID, Map<UUID, BookingModels.DisputeView>> disputes) {
	}

	/** Three statements for any number of enrolments (a page of the list reads them once, not once per row). */
	SessionFacts sessionFacts(List<UUID> enrolmentIds) {
		Map<UUID, Set<UUID>> refunded = new HashMap<>();
		Map<UUID, Set<UUID>> released = new HashMap<>();
		Map<UUID, Map<UUID, BookingModels.DisputeView>> disputes = new HashMap<>();
		if (enrolmentIds.isEmpty()) {
			return new SessionFacts(refunded, released, disputes);
		}
		this.jdbc.sql("select group_enrolment_id, group_session_id from tutoring_refunds where group_enrolment_id in (:e) and group_session_id is not null")
			.param("e", enrolmentIds)
			.query((rs, i) -> Map.entry(Rows.uuid(rs, "group_enrolment_id"), Rows.uuid(rs, "group_session_id")))
			.list()
			.forEach((x) -> refunded.computeIfAbsent(x.getKey(), (k) -> new HashSet<>()).add(x.getValue()));
		this.jdbc.sql("""
				select group_enrolment_id, group_session_id from tutor_wallet_entries where group_enrolment_id in (:e) and entry_type = 'EARNING_RELEASED'""")
			.param("e", enrolmentIds)
			.query((rs, i) -> Map.entry(Rows.uuid(rs, "group_enrolment_id"), Rows.uuid(rs, "group_session_id")))
			.list()
			.forEach((x) -> released.computeIfAbsent(x.getKey(), (k) -> new HashSet<>()).add(x.getValue()));
		this.jdbc.sql("""
				select group_enrolment_id, group_session_id, reason_code, status, outcome, opened_at, decided_at from tutoring_disputes where group_enrolment_id in (:e)""")
			.param("e", enrolmentIds)
			.query((rs, i) -> {
				disputes.computeIfAbsent(Rows.uuid(rs, "group_enrolment_id"), (k) -> new HashMap<>())
					.put(Rows.uuid(rs, "group_session_id"), new BookingModels.DisputeView(BookingModels.DisputeReason.valueOf(rs.getString("reason_code")),
							rs.getString("status"), rs.getString("outcome"), Rows.instant(rs, "opened_at"), Rows.instant(rs, "decided_at")));
				return 0;
			})
			.list();
		return new SessionFacts(refunded, released, disputes);
	}

	FamilyEnrolmentView familyView(Enrolment e, Instant now, SessionFacts facts) {
		Section s = this.store.findSection(e.sectionId(), false).orElseThrow();
		GroupClass c = this.store.findClass(s.classId(), false).orElseThrow();
		List<Session> sessions = this.store.sessions(s.id());
		LearnerRef learner = new LearnerRef(e.learnerId(), this.learners.usable(e.bookedBy(), e.learnerId()).map(LearnerView::firstName).orElse(null));
		TutorRef tutor = new TutorRef(e.tutorId(), this.tutors.displayName(e.tutorId()));
		boolean joinableSection = s.status() == SectionStatus.MIN_REACHED || s.status() == SectionStatus.FULL || s.status() == SectionStatus.RUNNING;
		List<FamilySessionView> sessionViews = new ArrayList<>();
		// the observer seat is the same window as the learner's and what the join checks first (the learner may still take part, the adult is
		// verified); asked only inside the window so that lists stay cheap, and once per enrolment
		Boolean mayObserve = null;
		// M47c: per session, the share refunded, the family's dispute and whether the tutor's earning was released (read for a whole page at once)
		SessionFacts own = (facts != null) ? facts : sessionFacts(List.of(e.id()));
		Set<UUID> refundedSessions = own.refunded().getOrDefault(e.id(), Set.of());
		Set<UUID> releasedSessions = own.released().getOrDefault(e.id(), Set.of());
		Map<UUID, BookingModels.DisputeView> disputes = own.disputes().getOrDefault(e.id(), Map.of());
		int holdDays = this.settings.earningsHoldDays();
		for (Session x : sessions) {
			Instant joinOpens = x.startsAt().minus(Duration.ofMinutes(this.settings.joinOpensMinutes()));
			boolean paid = e.pays(x.seq());
			boolean joinable = paid && joinableSection && x.status() == SessionStatus.SCHEDULED && !now.isBefore(joinOpens) && now.isBefore(x.endsAt());
			boolean canObserve = false;
			if (joinable) {
				if (mayObserve == null) {
					mayObserve = this.basis.learnerMayTakePart(e, s) && this.audience.verifiedAdult(e.bookedBy());
				}
				canObserve = mayObserve;
			}
			boolean refunded = refundedSessions.contains(x.id()) || (!paid && e.paymentId() != null && x.seq() <= e.sessionsPaid());
			// the window GroupDisputes.dispute checks (the same rule, read here for the button): a held session the enrolment pays for, not
			// refunded, not disputed, settled less than the earnings hold ago and not released
			Instant disputeUntil = (x.status() == SessionStatus.COMPLETED && paid && x.settledAt() != null) ? x.settledAt().plus(Duration.ofDays(holdDays)) : null;
			BookingModels.DisputeView dispute = disputes.get(x.id());
			boolean canDispute = disputeUntil != null && !refundedSessions.contains(x.id()) && dispute == null && now.isBefore(disputeUntil)
					&& !releasedSessions.contains(x.id());
			sessionViews.add(new FamilySessionView(x.id(), x.seq(), x.startsAt(), x.endsAt(), x.status(), paid, joinable, joinOpens, canObserve, refunded,
					canDispute, disputeUntil, dispute));
		}
		long refundNow = 0;
		boolean canCancel = false;
		if (e.status() == EnrolmentStatus.CONFIRMED) {
			int kept = GroupMoney.keptOnFamilyCancel(now, sessions.stream().map(Session::startsAt).toList(), this.settings.cancelFreeHours(e.countryCode()));
			if (kept < e.sessionsPaid()) {
				canCancel = true;
				refundNow = GroupMoney.sharesAfter(e.amountMinor(), e.sessionsPaid(), kept);
			}
		}
		boolean canPay = e.status() == EnrolmentStatus.HELD && e.holdExpiresAt().isAfter(now);
		String title = (c.erasedAt() == null) ? c.title() : null;
		return new FamilyEnrolmentView(e.id(), e.status(), learner, tutor, c.id(), title, s.id(), s.status(), s.dayOfWeek(), s.startTime(), s.timeZone(),
				s.mediaFormat(), e.sessionsPaid(), e.amountMinor(), e.currencyCode(), (e.status() == EnrolmentStatus.HELD) ? e.holdExpiresAt() : null,
				GroupPayments.PAYABLE_TYPE, e.id(), e.paymentId(), cancellation(e), e.keptSessions(), refunds(e.id()), sessionViews,
				new EnrolmentCapabilities(canPay, canCancel, refundNow), GroupReferences.enrolment(e.id()), s.ageGroups(), this.reviews.stateOf(e, now));
	}

	/**
	 * The receipt of an enrolment the caller paid (M47b, the lessons' receipt for a group enrolment): the booking adult only (the tutor,
	 * anybody else and an enrolment that does not exist are the same 404 {@code tutoring.group_enrolment_not_found}) and only for an
	 * enrolment with a verified successful payment of its own (404 {@code tutoring.receipt_not_found} otherwise: a hold, a hold that ran
	 * out). Number and reference are derived from ids ({@link GroupReferences}); a receipt stays readable after a cancellation or refund and
	 * says so through the status, the kept sessions and the refunds. Nothing is stored for it; no child's name.
	 */
	@Transactional(readOnly = true)
	public GroupReceiptView receipt(CurrentUser user, UUID enrolmentId) {
		this.audience.requireNotChild(user);
		this.audience.limitReads(user);
		Enrolment e = booked(user, enrolmentId);
		record Paid(long amountMinor, String currencyCode, Instant paidAt, String providerCode, String providerReference) {
		}
		Paid paid = (e.paymentId() == null) ? null
				: this.jdbc.sql("""
						select amount_minor, currency_code, completed_at, provider_code, provider_reference from payments
						 where id = :p and payer_id = :u and status in ('SUCCEEDED', 'REVERSED') and completed_at is not null""")
					.param("p", e.paymentId())
					.param("u", user.userId())
					.query((rs, i) -> new Paid(rs.getLong("amount_minor"), rs.getString("currency_code").trim(), Rows.instant(rs, "completed_at"),
							rs.getString("provider_code"), rs.getString("provider_reference")))
					.optional()
					.orElse(null);
		if (paid == null) {
			throw ApiException.notFound("tutoring.receipt_not_found");
		}
		Section s = this.store.findSection(e.sectionId(), false).orElseThrow();
		GroupClass c = this.store.findClass(s.classId(), false).orElseThrow();
		Instant first = this.store.sessions(s.id()).stream().findFirst().map(Session::startsAt).orElse(null);
		return new GroupReceiptView(e.id(), GroupReferences.enrolment(e.id()), GroupReferences.receipt(e.paymentId()),
				new TutorRef(e.tutorId(), this.tutors.displayName(e.tutorId())), c.id(), (c.erasedAt() == null) ? c.title() : null, s.id(), s.dayOfWeek(),
				s.startTime(), s.timeZone(), first, s.mediaFormat(), e.sessionsPaid(), paid.amountMinor(), paid.currencyCode(), paid.paidAt(),
				paid.providerCode(), paid.providerReference(), e.status(), e.keptSessions(), refunds(e.id()));
	}

	static BookingModels.CancellationView cancellation(Enrolment e) {
		return (e.cancelledAt() == null) ? null : new BookingModels.CancellationView(e.cancelledByRole(), e.cancelReason(), e.cancelledAt());
	}

	List<RefundView> refunds(UUID enrolmentId) {
		return this.jdbc.sql("""
				select id, amount_minor, currency_code, status, reason_code, requested_at, recorded_at from tutoring_refunds where group_enrolment_id = :e
				 order by requested_at, id""")
			.param("e", enrolmentId)
			.query((rs, i) -> new RefundView(Rows.uuid(rs, "id"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					RefundStatus.valueOf(rs.getString("status")), rs.getString("reason_code"), Rows.instant(rs, "requested_at"), Rows.instant(rs, "recorded_at")))
			.list();
	}

	// --- joining -------------------------------------------------------------------------------------

	/**
	 * A seat in a group session's classroom (runs outside a transaction: the classroom calls the provider). The tutor is the HOST; the booking
	 * adult of an enrolment that paid for the session takes the LEARNER seat named with the first names of their learners in it, or, with
	 * {@code observe}, an OBSERVER seat.
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public JoinTicketView join(CurrentUser user, UUID sessionId, boolean observe) {
		this.audience.requireNotChild(user);
		GroupParticipation.Participation p = this.participation.of(user.userId(), sessionId);
		if (p == null) {
			throw ApiException.notFound("tutoring.group_session_not_found");
		}
		SeatRole role;
		String name;
		if (p.tutor()) {
			if (!p.tutorMayHost()) {
				throw ApiException.conflict("tutoring.not_joinable");
			}
			role = SeatRole.HOST;
			name = displayName(this.tutors.displayName(p.section().tutorId()), "tutoring.classroom.tutor_name", user.userId());
		}
		else {
			if (p.learnerNames().isEmpty()) {
				throw ApiException.conflict("tutoring.learner_unavailable");
			}
			role = observe ? SeatRole.OBSERVER : SeatRole.LEARNER;
			name = observe ? displayName(null, "tutoring.classroom.observer_name", user.userId())
					: displayName(String.join(", ", p.learnerNames()), "tutoring.classroom.learner_name", user.userId());
		}
		JoinTicket ticket = this.classroom.join(GroupLifecycle.OWNER_TYPE, sessionId, new JoinRequest(role, user.userId(), name,
				MediaFormat.valueOf(p.section().mediaFormat()), p.session().startsAt(), p.session().endsAt(), p.section().tutorId()));
		return new JoinTicketView(ticket.token(), ticket.expiresAt(), ticket.roomRef(), ticket.provider(), role.name(), p.section().mediaFormat(), ticket.hostRef());
	}

	/** A name the provider may show: the given one (at most 40 characters), else the localized label of the key. */
	private String displayName(String preferred, String fallbackKey, UUID viewer) {
		String name = (preferred == null) ? "" : PlainText.clean(preferred);
		if (name.isBlank()) {
			String language = Optional.ofNullable(this.users.preferences(List.of(viewer)).get(viewer)).map(UserDirectory.UserPreferences::languageCode).orElse(null);
			Locale locale = (language == null) ? Locale.ENGLISH : Locale.forLanguageTag(language);
			name = this.messages.getMessage(fallbackKey, null, fallbackKey, locale);
		}
		int[] points = name.codePoints().limit(NAME_MAX).toArray();
		return new String(points, 0, points.length).strip();
	}

}
