package com.nemaz.school.fees.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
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
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.fees.application.CashSessionModels.CashAbsenceReason;
import com.nemaz.school.fees.application.CashSessionModels.CashCountView;
import com.nemaz.school.fees.application.CashSessionModels.CashDecision;
import com.nemaz.school.fees.application.CashSessionModels.CashDifferenceReason;
import com.nemaz.school.fees.application.CashSessionModels.CashRejectionReason;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionCloseForCashierRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionCloseRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionOpenRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionRejectRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionSignOffRequest;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionStatus;
import com.nemaz.school.fees.application.CashSessionModels.CashSessionView;
import com.nemaz.school.fees.application.FeePaymentModels.DecisionMode;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cashier sessions with a second person's sign-off (M31b, D30, D37).
 * <ul>
 * <li><b>Open</b> ({@code school.fees.record}): with the opening float, one open session per cashier and school. Cash the cashier
 * records while it is open belongs to it ({@link ManualPaymentService}).</li>
 * <li><b>Close</b> ({@code school.fees.record}, <b>only the cashier</b>): the counted amount. The server computes what is expected
 * (float plus the session's payments that are waiting or verified) and the difference, which needs a reason code. Each closing is
 * a row of its own; a count that was sent back is followed by another one.</li>
 * <li><b>Close for an absent cashier</b> ({@code school.fees.verify}, <b>not the cashier</b>): the same count with a reason
 * code, so that a session is never left open for good.</li>
 * <li><b>Sign off</b> or <b>reject</b> ({@code school.fees.verify}): by <b>a person who is neither the cashier nor the
 * counter</b> (the school's single-person mode is the only exception, flagged), naming the count they looked at. A sign-off needs every payment of the
 * session decided, and the expected amount unchanged since the count.</li>
 * </ul>
 * Every transition locks the session row first (the order everywhere: the session, then invoices, the credit account, the receipt
 * counter). Nothing recorded is edited. Audit rows carry ids, codes and flags: never an amount or a name.
 */
@Service
@Transactional
public class CashSessionService {

	private static final long MAX_AMOUNT_MINOR = 1_000_000_000_000L;

	private static final String SELECT = """
			select cs.*, u.display_name as cashier_name, c.name as campus_name, e.payments, e.pending, e.at_once, e.cash
			from cash_sessions cs
			join users u on u.id = cs.cashier_id
			left join campuses c on c.id = cs.campus_id
			cross join lateral (
			  select count(*) as payments,
			         count(*) filter (where m.status = 'PENDING') as pending,
			         count(*) filter (where m.status = 'VERIFIED' and m.verification_mode = 'CASH_SESSION') as at_once,
			         coalesce(sum(m.amount_minor) filter (where m.status in ('PENDING', 'VERIFIED')), 0) as cash
			  from manual_payments m where m.cash_session_id = cs.id) e""";

	private final FeeAccess access;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	private final Clock clock;

	CashSessionService(FeeAccess access, RateLimiter limiter, AuditLog audit, JdbcClient jdbc, Clock clock) {
		this.access = access;
		this.limiter = limiter;
		this.audit = audit;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	// --- open and close -------------------------------------------------------------------------------

	public CashSessionView open(CurrentUser user, UUID schoolId, CashSessionOpenRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_RECORD);
		recordLimit(user);
		requireAmount(r.openingFloatMinor());
		if (r.campusId() != null && !this.jdbc
			.sql("select exists (select 1 from campuses where id = :c and school_id = :s and status = 'ACTIVE')")
			.param("c", r.campusId())
			.param("s", schoolId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.badRequest("fee.campus_invalid");
		}
		UUID id = Ids.newId();
		int opened = this.jdbc.sql("""
				insert into cash_sessions (id, school_id, campus_id, cashier_id, currency_code, opening_float_minor, opened_at)
				values (:id, :s, :campus, :u, :c, :float, :at)
				on conflict (school_id, cashier_id) where status = 'OPEN' do nothing""")
			.param("id", id)
			.param("s", schoolId)
			.param("campus", r.campusId())
			.param("u", user.userId())
			.param("c", this.access.currency(schoolId))
			.param("float", r.openingFloatMinor())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.update();
		if (opened == 0) {
			throw ApiException.conflict("fee.cash_session_open");
		}
		this.audit.record(AuditEntry.of("fees.cash_session.open", AuditOutcome.SUCCESS)
			.target("cash_session", id)
			.school(schoolId)
			.metadata("campusId", (r.campusId() != null) ? r.campusId().toString() : null));
		return view(schoolId, id);
	}

	public CashSessionView close(CurrentUser user, UUID schoolId, UUID sessionId, CashSessionCloseRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_RECORD);
		recordLimit(user);
		requireAmount(r.countedMinor());
		Locked session = lock(schoolId, sessionId);
		if (!session.cashierId().equals(user.userId())) {
			throw ApiException.forbidden("fee.cash_session_not_yours");
		}
		count(user, schoolId, session, r.countedMinor(), r.differenceReasonCode(), null);
		return view(schoolId, sessionId);
	}

	public CashSessionView closeForCashier(CurrentUser user, UUID schoolId, UUID sessionId, CashSessionCloseForCashierRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		requireAmount(r.countedMinor());
		Locked session = lock(schoolId, sessionId);
		if (session.cashierId().equals(user.userId())) {
			throw ApiException.forbidden("fee.cash_session_own");
		}
		count(user, schoolId, session, r.countedMinor(), r.differenceReasonCode(), r.absenceReasonCode());
		return view(schoolId, sessionId);
	}

	/** Writes one closing of the locked session; {@code absence} is set exactly when the counter is not the cashier. */
	private void count(CurrentUser user, UUID schoolId, Locked session, long counted, CashDifferenceReason difference,
			CashAbsenceReason absence) {
		UUID sessionId = session.id();
		if (session.status() != CashSessionStatus.OPEN && session.status() != CashSessionStatus.REJECTED) {
			throw ApiException.conflict("fee.cash_session_state");
		}
		// read after the lock: a payment that was being recorded is either committed and counted, or joins no session
		long expected = session.openingFloat() + entries(sessionId).cash();
		boolean differs = counted != expected;
		CashDifferenceReason reason = differs ? difference : null;
		if (differs && reason == null) {
			throw ApiException.conflict("fee.cash_difference_reason_required");
		}
		UUID countId = Ids.newId();
		int attempt = this.jdbc.sql("select coalesce(max(attempt), 0) + 1 from cash_session_counts where session_id = :id")
			.param("id", sessionId)
			.query(Integer.class)
			.single();
		this.jdbc.sql("""
				insert into cash_session_counts (id, school_id, session_id, cashier_id, counted_by, absence_reason_code, attempt,
				                                 expected_minor, counted_minor, difference_reason_code, counted_at)
				values (:id, :s, :session, :cashier, :by, :absence, :attempt, :expected, :counted, :reason, :at)""")
			.param("id", countId)
			.param("s", schoolId)
			.param("session", sessionId)
			.param("cashier", session.cashierId())
			.param("by", user.userId())
			.param("absence", (absence != null) ? absence.name() : null)
			.param("attempt", attempt)
			.param("expected", expected)
			.param("counted", counted)
			.param("reason", (reason != null) ? reason.name() : null)
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.update();
		move(sessionId, CashSessionStatus.CLOSED);
		AuditEntry entry = AuditEntry.of((absence != null) ? "fees.cash_session.close_for_cashier" : "fees.cash_session.close",
				AuditOutcome.SUCCESS)
			.target("cash_session", sessionId)
			.school(schoolId)
			.metadata("countId", countId.toString())
			.metadata("attempt", attempt)
			.metadata("difference", differs)
			.metadata("reasonCode", (reason != null) ? reason.name() : null);
		if (absence != null) {
			entry = entry.metadata("cashierId", session.cashierId().toString()).metadata("absenceReasonCode", absence.name());
		}
		this.audit.record(entry);
	}

	// --- sign off, reject -----------------------------------------------------------------------------

	public CashSessionView signOff(CurrentUser user, UUID schoolId, UUID sessionId, CashSessionSignOffRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		Locked session = lock(schoolId, sessionId);
		Waiting count = waiting(session, r.countId());
		DecisionMode mode = decisionMode(schoolId, session, count, user.userId());
		Entries entries = entries(sessionId);
		if (entries.pending() > 0) {
			throw ApiException.conflict("fee.cash_session_pending_entries");
		}
		if (session.openingFloat() + entries.cash() != count.expected()) {
			throw ApiException.conflict("fee.cash_session_changed");
		}
		decide(count.id(), CashDecision.SIGNED_OFF, user.userId(), mode, null);
		move(sessionId, CashSessionStatus.SIGNED_OFF);
		this.audit.record(AuditEntry.of("fees.cash_session.sign_off", AuditOutcome.SUCCESS)
			.target("cash_session", sessionId)
			.school(schoolId)
			.metadata("countId", count.id().toString())
			.metadata("decisionMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, sessionId);
	}

	public CashSessionView reject(CurrentUser user, UUID schoolId, UUID sessionId, CashSessionRejectRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		CashRejectionReason reason = r.reasonCode();
		Locked session = lock(schoolId, sessionId);
		Waiting count = waiting(session, r.countId());
		DecisionMode mode = decisionMode(schoolId, session, count, user.userId());
		decide(count.id(), CashDecision.REJECTED, user.userId(), mode, reason);
		move(sessionId, CashSessionStatus.REJECTED);
		this.audit.record(AuditEntry.of("fees.cash_session.reject", AuditOutcome.SUCCESS)
			.target("cash_session", sessionId)
			.school(schoolId)
			.metadata("countId", count.id().toString())
			.metadata("reasonCode", reason.name())
			.metadata("decisionMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, sessionId);
	}

	// --- reads ----------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<CashSessionView> list(CurrentUser user, UUID schoolId, CashSessionStatus status, boolean mine, String cursor,
			Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		StringBuilder where = new StringBuilder(" where cs.school_id = :s");
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("s", schoolId).addValue("limit", size + 1);
		if (status != null) {
			where.append(" and cs.status = :status");
			params.addValue("status", status.name());
		}
		if (mine) {
			where.append(" and cs.cashier_id = :u");
			params.addValue("u", user.userId());
		}
		if (after != null) {
			where.append(" and cs.id < :after");
			params.addValue("after", after);
		}
		List<CashSessionView> rows = withCounts(this.jdbc.sql(SELECT + where + " order by cs.id desc limit :limit")
			.paramSource(params)
			.query(CashSessionService::map)
			.list());
		return FeePaging.page(rows, size, CashSessionView::id);
	}

	@Transactional(readOnly = true)
	public CashSessionView get(CurrentUser user, UUID schoolId, UUID sessionId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, sessionId);
	}

	// --- helpers --------------------------------------------------------------------------------------

	private void recordLimit(CurrentUser user) {
		this.limiter.consume("fee-payment-record-user", user.userId().toString(), 200, Duration.ofHours(1),
				ManualPaymentService.RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private void decideLimit(CurrentUser user) {
		this.limiter.consume("fee-payment-decide-user", user.userId().toString(), 200, Duration.ofHours(1),
				ManualPaymentService.RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private static void requireAmount(Long amount) {
		if (amount == null || amount < 0 || amount > MAX_AMOUNT_MINOR) {
			throw ApiException.badRequest("fee.cash_amount_invalid");
		}
	}

	private record Locked(UUID id, UUID cashierId, long openingFloat, CashSessionStatus status) {
	}

	private Locked lock(UUID schoolId, UUID sessionId) {
		return this.jdbc.sql("""
				select id, cashier_id, opening_float_minor, status from cash_sessions where id = :id and school_id = :s for update""")
			.param("id", sessionId)
			.param("s", schoolId)
			.query((rs, i) -> new Locked(Rows.uuid(rs, "id"), Rows.uuid(rs, "cashier_id"), rs.getLong("opening_float_minor"),
					CashSessionStatus.valueOf(rs.getString("status"))))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.cash_session_not_found"));
	}

	private record Entries(long cash, int pending) {
	}

	/** What the session's payments say now: the cash that counts (waiting or verified) and how many still wait. */
	private Entries entries(UUID sessionId) {
		return this.jdbc.sql("""
				select coalesce(sum(amount_minor) filter (where status in ('PENDING', 'VERIFIED')), 0) as cash,
				       count(*) filter (where status = 'PENDING') as pending
				from manual_payments where cash_session_id = :id""")
			.param("id", sessionId)
			.query((rs, i) -> new Entries(rs.getLong("cash"), rs.getInt("pending")))
			.single();
	}

	private record Waiting(UUID id, long expected, UUID countedBy) {
	}

	/** The cashier and whoever counted are both makers of a count: either one decides it only in single-person mode. */
	private DecisionMode decisionMode(UUID schoolId, Locked session, Waiting count, UUID actor) {
		UUID maker = actor.equals(count.countedBy()) ? count.countedBy() : session.cashierId();
		return this.access.moneyDecision(schoolId, maker, actor);
	}

	/** The count that waits for a decision, which must be the one the caller names (a recount is never decided unseen). */
	private Waiting waiting(Locked session, UUID countId) {
		if (session.status() != CashSessionStatus.CLOSED) {
			throw ApiException.conflict("fee.cash_session_state");
		}
		return this.jdbc.sql("select id, expected_minor, counted_by from cash_session_counts where session_id = :s and id = :id and decision is null")
			.param("s", session.id())
			.param("id", countId)
			.query((rs, i) -> new Waiting(Rows.uuid(rs, "id"), rs.getLong("expected_minor"), Rows.uuid(rs, "counted_by")))
			.optional()
			.orElseThrow(() -> ApiException.conflict("fee.cash_session_state"));
	}

	private void decide(UUID countId, CashDecision decision, UUID actor, DecisionMode mode, CashRejectionReason reason) {
		this.jdbc.sql("""
				update cash_session_counts set decision = :decision, decided_by = :by, decided_at = :at, decision_mode = :mode,
				       rejection_code = :code
				where id = :id""")
			.param("decision", decision.name())
			.param("by", actor)
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("mode", mode.name())
			.param("code", (reason != null) ? reason.name() : null)
			.param("id", countId)
			.update();
	}

	private void move(UUID sessionId, CashSessionStatus status) {
		this.jdbc.sql("update cash_sessions set status = :status, updated_at = now(), version = version + 1 where id = :id")
			.param("status", status.name())
			.param("id", sessionId)
			.update();
	}

	private CashSessionView view(UUID schoolId, UUID sessionId) {
		return withCounts(this.jdbc.sql(SELECT + " where cs.id = :id and cs.school_id = :s")
			.param("id", sessionId)
			.param("s", schoolId)
			.query(CashSessionService::map)
			.list()).stream().findFirst().orElseThrow(() -> ApiException.notFound("fee.cash_session_not_found"));
	}

	private List<CashSessionView> withCounts(List<CashSessionView> sessions) {
		if (sessions.isEmpty()) {
			return sessions;
		}
		Map<UUID, List<CashCountView>> counts = new HashMap<>();
		this.jdbc.sql("""
				select c.*, d.display_name as decider_name, k.display_name as counter_name from cash_session_counts c
				join users k on k.id = c.counted_by
				left join users d on d.id = c.decided_by
				where c.session_id in (:ids) order by c.session_id, c.attempt""")
			.param("ids", sessions.stream().map(CashSessionView::id).toList())
			.query((rs, i) -> counts.computeIfAbsent(Rows.uuid(rs, "session_id"), (id) -> new ArrayList<>()).add(count(rs)))
			.list();
		return sessions.stream().map((s) -> {
			List<CashCountView> own = counts.getOrDefault(s.id(), List.of());
			boolean changed = (s.status() == CashSessionStatus.CLOSED || s.status() == CashSessionStatus.SIGNED_OFF) && !own.isEmpty()
					&& own.getLast().expectedMinor() != s.expectedMinor();
			boolean single = own.stream().anyMatch((c) -> c.decisionMode() == DecisionMode.SINGLE_PERSON);
			return new CashSessionView(s.id(), s.campusId(), s.campusName(), s.cashierId(), s.cashierName(), s.currencyCode(),
					s.openingFloatMinor(), s.status(), s.openedAt(), s.paymentCount(), s.pendingCount(), s.acceptedAtOnceCount(),
					s.cashMinor(), s.expectedMinor(), changed, own, single);
		}).toList();
	}

	private static CashSessionView map(ResultSet rs, int i) throws SQLException {
		long openingFloat = rs.getLong("opening_float_minor");
		long cash = rs.getLong("cash");
		return new CashSessionView(Rows.uuid(rs, "id"), Rows.uuid(rs, "campus_id"), rs.getString("campus_name"),
				Rows.uuid(rs, "cashier_id"), rs.getString("cashier_name"), rs.getString("currency_code").trim(), openingFloat,
				CashSessionStatus.valueOf(rs.getString("status")), Rows.instant(rs, "opened_at"), rs.getInt("payments"),
				rs.getInt("pending"), rs.getInt("at_once"), cash, openingFloat + cash, false, List.of(), false);
	}

	private static CashCountView count(ResultSet rs) throws SQLException {
		String reason = rs.getString("difference_reason_code");
		String decision = rs.getString("decision");
		String mode = rs.getString("decision_mode");
		String rejection = rs.getString("rejection_code");
		String absence = rs.getString("absence_reason_code");
		return new CashCountView(Rows.uuid(rs, "id"), rs.getInt("attempt"), rs.getLong("expected_minor"), rs.getLong("counted_minor"),
				rs.getLong("difference_minor"), (reason != null) ? CashDifferenceReason.valueOf(reason) : null,
				Rows.instant(rs, "counted_at"), (decision != null) ? CashDecision.valueOf(decision) : null,
				Rows.uuid(rs, "decided_by"), rs.getString("decider_name"), Rows.instant(rs, "decided_at"),
				(mode != null) ? DecisionMode.valueOf(mode) : null,
				(rejection != null) ? CashRejectionReason.valueOf(rejection) : null, Rows.uuid(rs, "counted_by"),
				rs.getString("counter_name"), (absence != null) ? CashAbsenceReason.valueOf(absence) : null);
	}

}
