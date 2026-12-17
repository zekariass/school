package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.PlatformEnrolmentSession;
import com.nemaz.school.tutoring.application.GroupModels.PlatformEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.PlatformSectionView;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupModels.TutorSessionView;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform's side of group classes (docs 3, 6.3; D60): operations ({@code platform.tutoring.manage}, the reads also
 * {@code platform.tutoring.finance}) list and read weekly times with their sessions and enrolments (ids, money and states, no names; the
 * single read is audited and rate limited, fail closed), cancel a weekly time with a reason code (every family refunded for the sessions not
 * started) and cancel one enrolment (refunded for the sessions not started). <b>Nobody decides about their own class</b>: the tutor, a
 * booking adult or a payer of it is refused (409 {@code tutoring.own_lesson}). Refunds go through the lessons' finance steps
 * ({@link PlatformLessons#approve}, {@link PlatformLessons#record}).
 */
@Service
@Transactional
public class GroupPlatform {

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final GroupEnrolmentService enrolments;

	private final GroupClassService classes;

	private final LessonSettings settings;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	GroupPlatform(JdbcClient jdbc, GroupStore store, GroupLifecycle lifecycle, GroupEnrolmentService enrolments, GroupClassService classes,
			LessonSettings settings, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.enrolments = enrolments;
		this.classes = classes;
		this.settings = settings;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public CursorPage<PlatformSectionView> list(SectionStatus status, UUID tutorId, UUID classId, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("st", (status == null) ? null : status.name());
		params.put("t", tutorId);
		params.put("c", classId);
		params.put("n", n + 1);
		StringBuilder where = new StringBuilder("""
				where (cast(:st as text) is null or s.status = :st) and (cast(:t as uuid) is null or s.tutor_id = :t)
				  and (cast(:c as uuid) is null or s.class_id = :c)""");
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("cAt", BookingStore.ts(Instant.parse(parts.get(0))));
				params.put("cId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			where.append(" and (s.created_at, s.id) < (:cAt, :cId)");
		}
		where.append(" order by s.created_at desc, s.id desc limit :n");
		Instant now = this.clock.instant();
		List<PlatformSectionView> views = this.store.sections(where.toString(), params).stream().map((s) -> view(s, now, false)).toList();
		return CursorPage.fromOverfetch(views, n, (v) -> Cursors.encode(v.createdAt().toString(), v.id().toString()));
	}

	/** One weekly time with its sessions and enrolments (audited and rate limited). */
	public PlatformSectionView get(CurrentUser user, UUID sectionId) {
		this.limiter.consume("tutoring-ops-read", user.userId().toString(), 300, Duration.ofHours(1), GroupAudience.RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Section s = this.store.findSection(sectionId, false).orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		this.audit.record(AuditEntry.of("tutoring.group_section.read", AuditOutcome.SUCCESS).target("tutoring_group_section", s.id()));
		return view(s, this.clock.instant(), true);
	}

	/** One enrolment (ids, money, states, refunds, no names) by id, audited and rate limited like the weekly time's read (M47b). */
	public PlatformEnrolmentView getEnrolment(CurrentUser user, UUID enrolmentId) {
		this.limiter.consume("tutoring-ops-read", user.userId().toString(), 300, Duration.ofHours(1), GroupAudience.RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Enrolment e = this.store.findEnrolment(enrolmentId, false).orElseThrow(() -> ApiException.notFound("tutoring.group_enrolment_not_found"));
		this.audit.record(AuditEntry.of("tutoring.group_enrolment.read", AuditOutcome.SUCCESS).target("tutoring_group_enrolment", e.id()));
		return enrolmentDetail(e);
	}

	private PlatformEnrolmentView enrolmentView(Enrolment e) {
		return enrolmentView(e, null);
	}

	private PlatformEnrolmentView enrolmentView(Enrolment e, List<PlatformEnrolmentSession> sessions) {
		return new PlatformEnrolmentView(e.id(), e.status(), e.bookedBy(), e.learnerId(), e.amountMinor(), e.currencyCode(), e.sessionsPaid(),
				e.commissionBps(), e.paymentId(), e.keptSessions(), GroupEnrolmentService.cancellation(e), this.enrolments.refunds(e.id()), e.createdAt(),
				e.sectionId(), GroupReferences.enrolment(e.id()), sessions);
	}

	/**
	 * The enrolment with, per session, its share and what became of it (M47c): what finance needs to refund held sessions. refundable is the
	 * rule {@link GroupDisputes#refundSessions} checks again under the locks.
	 */
	PlatformEnrolmentView enrolmentDetail(Enrolment e) {
		Set<UUID> refunded = new HashSet<>(this.jdbc.sql("select group_session_id from tutoring_refunds where group_enrolment_id = :e and group_session_id is not null")
			.param("e", e.id())
			.query(UUID.class)
			.list());
		Set<UUID> released = new HashSet<>(this.jdbc.sql("""
				select group_session_id from tutor_wallet_entries where group_enrolment_id = :e and entry_type = 'EARNING_RELEASED'""")
			.param("e", e.id())
			.query(UUID.class)
			.list());
		Map<UUID, String> disputes = new HashMap<>();
		this.jdbc.sql("select group_session_id, status from tutoring_disputes where group_enrolment_id = :e")
			.param("e", e.id())
			.query((rs, i) -> Map.entry(Rows.uuid(rs, "group_session_id"), rs.getString("status")))
			.list()
			.forEach((x) -> disputes.put(x.getKey(), x.getValue()));
		List<PlatformEnrolmentSession> sessions = new ArrayList<>();
		for (Session x : this.store.sessions(e.sectionId())) {
			boolean paid = e.pays(x.seq());
			long share = (x.seq() <= e.sessionsPaid()) ? GroupMoney.share(e.amountMinor(), e.sessionsPaid(), x.seq()) : 0;
			boolean isRefunded = refunded.contains(x.id()) || (!paid && e.paymentId() != null && x.seq() <= e.sessionsPaid());
			String dispute = disputes.get(x.id());
			boolean refundable = e.paymentId() != null && x.status() == SessionStatus.COMPLETED && paid && !refunded.contains(x.id()) && !"OPEN".equals(dispute);
			sessions.add(new PlatformEnrolmentSession(x.id(), x.seq(), x.startsAt(), x.status(), share, paid, isRefunded, released.contains(x.id()), dispute,
					refundable));
		}
		return enrolmentView(e, sessions);
	}

	private PlatformSectionView view(Section s, Instant now, boolean detail) {
		List<TutorSessionView> sessions = null;
		List<PlatformEnrolmentView> enrolmentViews = null;
		Long tutorCancellations = null;
		if (detail) {
			Map<UUID, Integer> openDisputes = this.store.openDisputesBySession(s.id());
			sessions = this.store.sessions(s.id())
				.stream()
				.map((x) -> new TutorSessionView(x.id(), x.seq(), x.startsAt(), x.endsAt(), x.status(), 0, false,
						x.startsAt().minus(Duration.ofMinutes(this.settings.joinOpensMinutes())), openDisputes.getOrDefault(x.id(), 0)))
				.toList();
			enrolmentViews = this.store.enrolments("where e.section_id = :s order by e.created_at, e.id", Map.of("s", s.id()))
				.stream()
				.map(this::enrolmentView)
				.toList();
			tutorCancellations = this.jdbc.sql("select count(*) from tutoring_group_sections where tutor_id = :t and cancelled_by_role = 'TUTOR'")
				.param("t", s.tutorId())
				.query(Long.class)
				.single();
		}
		Instant firstSessionAt = this.jdbc.sql("select starts_at from tutoring_group_sessions where section_id = :s and seq = 1")
			.param("s", s.id())
			.query((rs, i) -> Rows.instant(rs, "starts_at"))
			.optional()
			.orElse(null);
		return new PlatformSectionView(s.id(), s.classId(), s.tutorId(), s.status(), s.dayOfWeek(), s.startTime(), s.timeZone(), s.firstSessionOn(),
				s.sessionCount(), s.enrolmentDeadline(), s.priceMinor(), s.currencyCode(), s.countryCode(), s.minLearners(), s.maxLearners(),
				this.store.seatsTaken(s.id(), now), this.store.confirmed(s.id()), GroupClassService.cancellation(s), sessions, enrolmentViews, tutorCancellations,
				s.createdAt(), firstSessionAt, s.ageGroups(), s.home() ? GroupModels.DeliveryMode.HOME : GroupModels.DeliveryMode.ONLINE);
	}

	/** Operations cancel a published weekly time that has a session still to start: every family is refunded the sessions not started. */
	public PlatformSectionView cancelSection(CurrentUser user, UUID sectionId, CancelReason reason) {
		if (!reason.allowedFor("PLATFORM")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		Section s = this.store.findSection(sectionId, true).orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		requireNotOwnSection(user, s);
		Instant now = this.clock.instant();
		this.classes.requireCancellable(s, now);
		this.lifecycle.cancelSection(s, "PLATFORM", user.userId(), reason, now, true);
		return view(this.store.findSection(sectionId, false).orElseThrow(), now, true);
	}

	/** Operations cancel one paid enrolment: refunded for every session that has not started. */
	public PlatformSectionView cancelEnrolment(CurrentUser user, UUID enrolmentId, CancelReason reason) {
		if (!reason.allowedFor("PLATFORM")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		Enrolment peek = this.store.findEnrolment(enrolmentId, false).orElseThrow(() -> ApiException.notFound("tutoring.group_enrolment_not_found"));
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Enrolment e = this.store.findEnrolment(enrolmentId, true).orElseThrow();
		UUID me = user.userId();
		if (me.equals(e.tutorId()) || me.equals(e.bookedBy()) || me.equals(payer(e.paymentId()))) {
			throw ApiException.conflict("tutoring.own_lesson");
		}
		if (e.status() != EnrolmentStatus.CONFIRMED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		List<Session> sessions = this.store.sessions(s.id());
		int kept = GroupMoney.started(now, sessions.stream().map(Session::startsAt).toList());
		if (kept >= e.sessionsPaid() || sessions.stream().noneMatch((x) -> x.status() == SessionStatus.SCHEDULED && x.startsAt().isAfter(now))) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		this.lifecycle.cancelEnrolment(s, e, kept, "PLATFORM", me, reason, now, true);
		return view(this.store.findSection(s.id(), false).orElseThrow(), now, true);
	}

	private UUID payer(UUID paymentId) {
		return (paymentId == null) ? null
				: this.jdbc.sql("select payer_id from payments where id = :p").param("p", paymentId).query(UUID.class).optional().orElse(null);
	}

	/** The tutor of the weekly time, and every booking adult and payer of an enrolment in it, are refused. */
	private void requireNotOwnSection(CurrentUser user, Section s) {
		UUID me = user.userId();
		boolean own = me.equals(s.tutorId()) || this.jdbc.sql("""
				select exists (select 1 from tutoring_group_enrolments e left join payments p on p.group_enrolment_id = e.id
				                where e.section_id = :s and (e.booked_by = :me or p.payer_id = :me))
				    or exists (select 1 from tutoring_group_places pl where pl.section_id = :s and pl.requested_by = :me)""")
			.param("s", s.id())
			.param("me", me)
			.query(Boolean.class)
			.single();
		if (own) {
			throw ApiException.conflict("tutoring.own_lesson");
		}
	}

}
