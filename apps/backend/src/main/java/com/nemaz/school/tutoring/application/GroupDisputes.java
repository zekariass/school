package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.BookingModels.DisputeDecisionReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeReason;
import com.nemaz.school.tutoring.application.BookingModels.DisputeRequest;
import com.nemaz.school.tutoring.application.BookingModels.PlatformRefundReason;
import com.nemaz.school.tutoring.application.GroupModels.DisputeOutcome;
import com.nemaz.school.tutoring.application.GroupModels.FamilyEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.PlatformEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.PlatformGroupDisputeView;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Disputes of a held group session and the platform's refund of sessions already settled (M47c, docs/Tutor_Marketplace.md 6.3), the group
 * twin of the lessons' dispute and refund (M46): the same {@code tutoring_disputes} rows (one enrolment's share of one session instead of a
 * booking), the same reason lists, the same refund records approved and recorded by finance, the same ledger rows. Rules every change keeps:
 * <ul>
 * <li><b>Who disputes what, when.</b> The booking adult of an enrolment that pays for a session that <b>took place</b> (COMPLETED: the tutor
 * taught it), whose share was not refunded, once per enrolment and session, from the session's settlement until
 * {@code tutoring.earnings_hold_days} later (the same instant the release job may release it; the boundary belongs to the release), and only
 * while the share was not released. A reason code from the lessons' closed list and an optional note of at most 1,000 characters that is
 * kept only in {@code tutoring_disputes} (read by operations in the audited single read; anonymised by {@link TutoringRetention}). Not
 * {@code @Idempotent} (the answer names the learner); a repeat is 409.</li>
 * <li><b>While a dispute is open its share is not released</b>: the release job skips it and asks again under the enrolment's row lock
 * ({@link GroupJobs#releaseOne}); every write here takes the section's lock and then the enrolment's (the module's order), so a dispute and a
 * release never interleave.</li>
 * <li><b>Operations decide</b> ({@code platform.tutoring.manage}): COMPLETED (the share is released at once when the hold has passed, else
 * by the job at its time) or REFUNDED (a refund record of that share, and REVERSAL + COMMISSION_REVERSAL written when decided: from the
 * available balance under the wallet lock when it had been released, else from pending). Nobody decides about their own class: the tutor,
 * the booking adult and the payer are 409 {@code tutoring.own_lesson}.</li>
 * <li><b>Finance refunds settled sessions</b> ({@code platform.tutoring.finance}): one or more taught sessions of an enrolment, each share at
 * most once (the refunds' unique index per payment and session) and never more than the payment less what is owed back already; never a
 * session with an open dispute; the rows of one decision share a batch, so the second-person rule of the finance steps compares their total
 * with {@code tutoring.refund_second_approval_minor}. The same own-lesson rule.</li>
 * <li>Audit rows carry ids, codes and amounts; notices are generic ({@link GroupNotices}); the note never leaves its column.</li>
 * </ul>
 */
@Service
@Transactional
public class GroupDisputes {

	private static final int NOTE_MAX = 1000;

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final TutorWallet wallet;

	private final GroupNotices notices;

	private final GroupAudience audience;

	private final GroupEnrolmentService enrolments;

	private final GroupPlatform platform;

	private final LessonSettings settings;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	GroupDisputes(JdbcClient jdbc, GroupStore store, TutorWallet wallet, GroupNotices notices, GroupAudience audience, GroupEnrolmentService enrolments,
			GroupPlatform platform, LessonSettings settings, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.wallet = wallet;
		this.notices = notices;
		this.audience = audience;
		this.enrolments = enrolments;
		this.platform = platform;
		this.settings = settings;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	/** The end of the window to dispute a settled session: the session's settlement plus the earnings hold (null before it was settled). */
	Instant disputeUntil(Session x) {
		return (x.settledAt() == null) ? null : x.settledAt().plus(Duration.ofDays(this.settings.earningsHoldDays()));
	}

	// --- the family ------------------------------------------------------------------------------------

	/** The booking adult disputes the enrolment's share of one held session inside the earnings hold; platform operations decide. */
	public FamilyEnrolmentView dispute(CurrentUser user, UUID enrolmentId, UUID sessionId, DisputeRequest r) {
		this.audience.requireNotChild(user);
		this.audience.limitWrites(user);
		Enrolment peek = this.store.findEnrolment(enrolmentId, false)
			.filter((e) -> user.userId().equals(e.bookedBy()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_enrolment_not_found"));
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Enrolment e = this.store.findEnrolment(enrolmentId, true).orElseThrow();
		Session x = this.store.findSession(sessionId, false)
			.filter((found) -> found.sectionId().equals(s.id()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_session_not_found"));
		Instant now = this.clock.instant();
		if (x.status() != SessionStatus.COMPLETED || !e.pays(x.seq()) || this.store.sessionRefunded(e.paymentId(), x.id())) {
			throw ApiException.conflict("tutoring.group_session_not_disputable");
		}
		if (disputeOf(e.id(), x.id()) != null) {
			throw ApiException.conflict("tutoring.group_session_already_disputed");
		}
		Instant until = disputeUntil(x);
		if (until == null || !now.isBefore(until) || this.wallet.sessionReleased(e.id(), x.id())) {
			throw ApiException.conflict("tutoring.group_dispute_window_passed");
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
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutoring_disputes (id, group_enrolment_id, group_session_id, opened_by, reason_code, note, opened_at)
				values (:id, :e, :s, :by, :r, :n, :now)""")
			.param("id", id)
			.param("e", e.id())
			.param("s", x.id())
			.param("by", user.userId())
			.param("r", r.reasonCode().name())
			.param("n", note)
			.param("now", BookingStore.ts(now))
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_session.dispute", AuditOutcome.SUCCESS)
			.target("tutoring_group_enrolment", e.id())
			.metadata("session", x.id().toString())
			.metadata("dispute", id.toString())
			.metadata("reason", r.reasonCode().name())
			.metadata("withNote", note != null));
		this.notices.sessionDisputed(e.tutorId(), s.id(), id);
		return this.enrolments.familyView(this.store.findEnrolment(enrolmentId, false).orElseThrow(), now);
	}

	/** The family's dispute of the enrolment's share of the session: reason, status and outcome (never the note). */
	BookingModels.DisputeView disputeOf(UUID enrolmentId, UUID sessionId) {
		return this.jdbc.sql("""
				select reason_code, status, outcome, opened_at, decided_at from tutoring_disputes where group_enrolment_id = :e and group_session_id = :s""")
			.param("e", enrolmentId)
			.param("s", sessionId)
			.query((rs, i) -> new BookingModels.DisputeView(DisputeReason.valueOf(rs.getString("reason_code")), rs.getString("status"), rs.getString("outcome"),
					Rows.instant(rs, "opened_at"), Rows.instant(rs, "decided_at")))
			.optional()
			.orElse(null);
	}

	// --- operations ------------------------------------------------------------------------------------

	private record DisputeRow(UUID id, UUID enrolmentId, UUID sessionId, DisputeReason reason, String note, String status, String outcome,
			String decisionReason, Instant openedAt, Instant decidedAt) {

		@Override
		public String toString() {
			return "DisputeRow[id=" + this.id + ", note=redacted, status=" + this.status + "]";
		}

	}

	private static final String DISPUTE_COLUMNS = """
			d.id, d.group_enrolment_id, d.group_session_id, d.reason_code, d.note, d.status, d.outcome, d.decision_reason, d.opened_at, d.decided_at""";

	private static DisputeRow disputeRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new DisputeRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "group_enrolment_id"), Rows.uuid(rs, "group_session_id"),
				DisputeReason.valueOf(rs.getString("reason_code")), rs.getString("note"), rs.getString("status"), rs.getString("outcome"),
				rs.getString("decision_reason"), Rows.instant(rs, "opened_at"), Rows.instant(rs, "decided_at"));
	}

	private PlatformGroupDisputeView view(DisputeRow d, boolean withNote) {
		Enrolment e = this.store.findEnrolment(d.enrolmentId(), false).orElseThrow();
		Session x = this.store.findSession(d.sessionId(), false).orElseThrow();
		long share = GroupMoney.share(e.amountMinor(), e.sessionsPaid(), x.seq());
		return new PlatformGroupDisputeView(d.id(), e.id(), x.id(), e.sectionId(), e.tutorId(), e.bookedBy(), x.seq(), x.startsAt(), share, e.currencyCode(),
				d.reason(), withNote ? d.note() : null, d.status(), d.outcome(), d.decisionReason(), d.openedAt(), d.decidedAt(),
				this.wallet.sessionReleased(e.id(), x.id()), GroupReferences.enrolment(e.id()));
	}

	/** The disputes of group sessions by status (OPEN first in the queue: oldest first), ids, codes and money only (no note); keyset paging. */
	@Transactional(readOnly = true)
	public CursorPage<PlatformGroupDisputeView> list(String status, String cursor, Integer limit) {
		if (status != null && !status.equals("OPEN") && !status.equals("DECIDED")) {
			throw ApiException.badRequest("validation_failed");
		}
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		// one statement for the page: the dispute, its enrolment's money, the session's number and start, and whether the share was released
		List<PlatformGroupDisputeView> rows = this.jdbc.sql("select " + DISPUTE_COLUMNS + """
				, e.section_id, e.tutor_id, e.booked_by, e.amount_minor, e.sessions_paid, e.currency_code, x.seq, x.starts_at,
				  exists (select 1 from tutor_wallet_entries w where w.group_enrolment_id = d.group_enrolment_id and w.group_session_id = d.group_session_id
				           and w.entry_type = 'EARNING_RELEASED') as released
				  from tutoring_disputes d join tutoring_group_enrolments e on e.id = d.group_enrolment_id
				  join tutoring_group_sessions x on x.id = d.group_session_id
				 where (cast(:st as text) is null or d.status = :st)
				   and (cast(:at as timestamptz) is null or (d.opened_at, d.id) > (:at, :after))
				 order by d.opened_at, d.id limit :n""")
			.param("st", status)
			.param("at", BookingStore.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query((rs, i) -> {
				DisputeRow d = disputeRow(rs, i);
				int seq = rs.getInt("seq");
				long share = GroupMoney.share(rs.getLong("amount_minor"), rs.getInt("sessions_paid"), seq);
				return new PlatformGroupDisputeView(d.id(), d.enrolmentId(), d.sessionId(), Rows.uuid(rs, "section_id"), Rows.uuid(rs, "tutor_id"),
						Rows.uuid(rs, "booked_by"), seq, Rows.instant(rs, "starts_at"), share, rs.getString("currency_code").trim(), d.reason(), null, d.status(),
						d.outcome(), d.decisionReason(), d.openedAt(), d.decidedAt(), rs.getBoolean("released"), GroupReferences.enrolment(d.enrolmentId()));
			})
			.list();
		return CursorPage.fromOverfetch(rows, n, (v) -> Cursors.encode(v.openedAt().toString(), v.id().toString()));
	}

	/** One dispute with the family's note (audited and rate limited, fails closed: the note is the family's words). */
	public PlatformGroupDisputeView get(CurrentUser user, UUID disputeId) {
		this.limiter.consume("tutoring-ops-read", user.userId().toString(), 300, Duration.ofHours(1), GroupAudience.RATE_CODE, RateLimiter.FailureMode.CLOSED);
		DisputeRow d = find(disputeId, false);
		this.audit.record(AuditEntry.of("tutoring.group_dispute.read", AuditOutcome.SUCCESS).target("tutoring_dispute", d.id()));
		return view(d, true);
	}

	private DisputeRow find(UUID disputeId, boolean lock) {
		return this.jdbc.sql("select " + DISPUTE_COLUMNS + " from tutoring_disputes d where d.id = :id and d.group_enrolment_id is not null"
				+ (lock ? " for update" : ""))
			.param("id", disputeId)
			.query(GroupDisputes::disputeRow)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.group_dispute_not_found"));
	}

	/**
	 * Operations decide an OPEN dispute: COMPLETED releases the share (now when the hold has passed, else by the job) and REFUNDED owes it back
	 * with the earning reversed when decided.
	 */
	public PlatformGroupDisputeView decide(CurrentUser user, UUID disputeId, DisputeOutcome outcome, DisputeDecisionReason reason) {
		if (!reason.fits(outcome == DisputeOutcome.REFUNDED)) {
			throw ApiException.badRequest("tutoring.dispute_reason_invalid");
		}
		DisputeRow peek = find(disputeId, false);
		Enrolment listed = this.store.findEnrolment(peek.enrolmentId(), false).orElseThrow();
		this.store.findSection(listed.sectionId(), true).orElseThrow();
		Enrolment e = this.store.findEnrolment(listed.id(), true).orElseThrow();
		DisputeRow d = find(disputeId, true);
		requireNotOwn(user, e);
		if (!"OPEN".equals(d.status())) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Session x = this.store.findSession(d.sessionId(), false).orElseThrow();
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutoring_disputes set status = 'DECIDED', outcome = :o, decision_reason = :r, decided_by = :by, decided_at = :now where id = :id and status = 'OPEN'""")
			.param("o", outcome.name())
			.param("r", reason.name())
			.param("by", user.userId())
			.param("now", BookingStore.ts(now))
			.param("id", d.id())
			.update();
		long share = GroupMoney.share(e.amountMinor(), e.sessionsPaid(), x.seq());
		boolean releasedNow = false;
		if (outcome == DisputeOutcome.COMPLETED) {
			Instant until = disputeUntil(x);
			if (until != null && !now.isBefore(until) && this.wallet.releaseSession(e, x.id(), now)) {
				releasedNow = true;
				this.notices.released(e.tutorId(), x.id());
			}
		}
		else {
			// the same cap as a finance refund: never more than was paid, less everything owed back of the payment already; and the share of
			// this session once (the unique index): either refusal rolls the whole decision back
			if (e.paymentId() == null || this.store.refundedOf(e.paymentId()) + share > e.amountMinor()) {
				throw ApiException.conflict("tutoring.group_refund_exceeds_paid");
			}
			if (!this.store.insertRefund(e.id(), x.id(), e.paymentId(), share, e.currencyCode(), "DISPUTE_UPHELD", user.userId(), now)) {
				throw ApiException.conflict("tutoring.group_refund_exceeds_paid");
			}
			this.wallet.reverseSession(e, x.id(), now);
		}
		this.audit.record(AuditEntry.of("tutoring.group_dispute.decide", AuditOutcome.SUCCESS)
			.target("tutoring_dispute", d.id())
			.metadata("enrolment", e.id().toString())
			.metadata("session", x.id().toString())
			.metadata("outcome", outcome.name())
			.metadata("reason", reason.name())
			.metadata("amountMinor", share)
			.metadata("releasedNow", releasedNow));
		this.notices.disputeDecided(e, d.id());
		return view(find(disputeId, false), false);
	}

	/** The tutor, the booking adult and the payer of the enrolment's payment never decide about it (409 {@code tutoring.own_lesson}). */
	private void requireNotOwn(CurrentUser user, Enrolment e) {
		UUID me = user.userId();
		UUID payer = (e.paymentId() == null) ? null
				: this.jdbc.sql("select payer_id from payments where id = :p").param("p", e.paymentId()).query(UUID.class).optional().orElse(null);
		if (me.equals(e.tutorId()) || me.equals(e.bookedBy()) || me.equals(payer)) {
			throw ApiException.conflict("tutoring.own_lesson");
		}
	}

	// --- finance: refunds of settled sessions -----------------------------------------------------------

	/**
	 * Finance refunds held sessions of an enrolment after settlement (goodwill, a service failure): each share once, never more than was paid
	 * less what is owed back already, never a session with an open dispute; the earnings are reversed when decided (from the available
	 * balance under the wallet lock when released), so payouts cannot race it.
	 */
	public PlatformEnrolmentView refundSessions(CurrentUser user, UUID enrolmentId, List<UUID> sessionIds, PlatformRefundReason reason) {
		if (sessionIds == null || sessionIds.isEmpty() || new HashSet<>(sessionIds).size() != sessionIds.size()) {
			throw ApiException.badRequest("tutoring.group_refund_invalid");
		}
		Enrolment listed = this.store.findEnrolment(enrolmentId, false).orElseThrow(() -> ApiException.notFound("tutoring.group_enrolment_not_found"));
		Section s = this.store.findSection(listed.sectionId(), true).orElseThrow();
		Enrolment e = this.store.findEnrolment(enrolmentId, true).orElseThrow();
		requireNotOwn(user, e);
		if (e.paymentId() == null) {
			throw ApiException.conflict("tutoring.group_session_not_refundable");
		}
		Map<UUID, Session> sessions = new java.util.HashMap<>();
		for (Session x : this.store.sessions(s.id())) {
			sessions.put(x.id(), x);
		}
		List<Session> chosen = new ArrayList<>();
		long total = 0;
		for (UUID id : sessionIds) {
			Session x = sessions.get(id);
			if (x == null) {
				throw ApiException.notFound("tutoring.group_session_not_found");
			}
			if (x.status() != SessionStatus.COMPLETED || !e.pays(x.seq())) {
				throw ApiException.conflict("tutoring.group_session_not_refundable");
			}
			if (this.store.openDispute(e.id(), x.id())) {
				throw ApiException.conflict("tutoring.group_session_disputed");
			}
			if (this.store.sessionRefunded(e.paymentId(), x.id())) {
				throw ApiException.conflict("tutoring.group_refund_exceeds_paid");
			}
			chosen.add(x);
			total += GroupMoney.share(e.amountMinor(), e.sessionsPaid(), x.seq());
		}
		// never more than was paid, less everything owed back of the payment already (whole and per session)
		if (this.store.refundedOf(e.paymentId()) + total > e.amountMinor()) {
			throw ApiException.conflict("tutoring.group_refund_exceeds_paid");
		}
		Instant now = this.clock.instant();
		UUID batch = Ids.newId();
		for (Session x : chosen) {
			long share = GroupMoney.share(e.amountMinor(), e.sessionsPaid(), x.seq());
			if (!this.store.insertSessionRefund(e.id(), x.id(), e.paymentId(), share, e.currencyCode(), reason.name(), user.userId(), batch, now)) {
				// the unique index met a refund written since the check: nothing of this decision stays
				throw ApiException.conflict("tutoring.group_refund_exceeds_paid");
			}
			this.wallet.reverseSession(e, x.id(), now);
		}
		this.audit.record(AuditEntry.of("tutoring.group_session.refund", AuditOutcome.SUCCESS)
			.target("tutoring_group_enrolment", e.id())
			.metadata("batch", batch.toString())
			.metadata("sessions", chosen.size())
			.metadata("reason", reason.name())
			.metadata("amountMinor", total)
			.metadata("currency", e.currencyCode()));
		this.notices.earningReversed(e.tutorId(), batch);
		return this.platform.enrolmentDetail(this.store.findEnrolment(enrolmentId, false).orElseThrow());
	}

}
