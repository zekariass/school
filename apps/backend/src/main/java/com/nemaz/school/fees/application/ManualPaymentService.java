package com.nemaz.school.fees.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
import com.nemaz.school.fees.application.FeeLedger.Applied;
import com.nemaz.school.fees.application.FeeLedger.Money;
import com.nemaz.school.fees.application.FeePaymentModels.DecisionMode;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentMethod;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentRequest;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ManualPaymentView;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.fees.application.FeePaymentModels.RejectRequest;
import com.nemaz.school.fees.application.FeePaymentModels.RejectionReason;
import com.nemaz.school.fees.application.FeePaymentModels.VerificationMode;
import com.nemaz.school.fees.application.FeePaymentModels.VoidReason;
import com.nemaz.school.fees.application.FeePaymentModels.VoidRequest;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cash, cheques and deposit slips (M31b, D30), with the two-person rule on every step that moves money:
 * <ul>
 * <li><b>Record</b> ({@code school.fees.record}, the bursar): the payment is PENDING; nothing is allocated and no receipt exists.
 * The amount is what was handed over, in the school's currency; above what the student owes (the named invoice, or all open
 * invoices, less what is already pending) it is refused unless the bursar keeps the rest as a credit. A recorded payment is never
 * edited (the database refuses it).</li>
 * <li><b>Verify</b> or <b>reject</b> ({@code school.fees.verify}): by <b>a person other than the recorder</b>; only the school's
 * {@code fees.single_person_mode} lets the recorder do it, and then the row ({@code verification_mode = SINGLE_PERSON}) and the
 * audit are flagged ({@code fees.second_approval} does not relax this: it is about schedules and runs). Verifying allocates the
 * money, keeps any rest as a credit, settles the invoices from their totals and issues the receipt, in one transaction.</li>
 * <li><b>Cash sessions</b> ({@link CashSessionService}): cash recorded while the recorder has an open session belongs to it. Only
 * when the school set both {@code fees.cash.approval_threshold_minor} and {@code fees.cash.session_at_once_limit_minor} is cash
 * below the threshold, in a session opened on the school's today and within the session's limit, VERIFIED at once
 * ({@code verification_mode = CASH_SESSION}) and covered by the session's sign-off; otherwise it waits like everything else
 * (recording is never refused for it).</li>
 * <li><b>Void</b> ({@code school.fees.void}): a VERIFIED payment, by a person other than the recorder (same exception), with a reason
 * code: negative allocation and credit rows, the invoices settled again from the totals, the receipt VOIDED. History stays.</li>
 * </ul>
 * Every money step is rate limited per person (failing closed). Audit rows carry ids, codes and the flag: never an amount, a name
 * or a reference.
 */
@Service
@Transactional
public class ManualPaymentService {

	static final String RATE_CODE = "fee.rate_limited";

	private static final long MAX_AMOUNT_MINOR = 1_000_000_000_000L;

	private static final String SELECT = """
			select m.*, u.display_name as student_name, r.display_name as recorder_name, i.invoice_number,
			       vu.display_name as verifier_name, ru.display_name as rejecter_name, xu.display_name as voider_name,
			       (select rc.id from receipts rc where rc.manual_payment_id = m.id) as receipt_id
			from manual_payments m join users u on u.id = m.student_id join users r on r.id = m.recorded_by
			left join users vu on vu.id = m.verified_by
			left join users ru on ru.id = m.rejected_by
			left join users xu on xu.id = m.voided_by
			left join invoices i on i.id = m.invoice_id""";

	private final FeeAccess access;

	private final FeeLedger ledger;

	private final FeeReceiptNotices notices;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	private final Clock clock;

	ManualPaymentService(FeeAccess access, FeeLedger ledger, FeeReceiptNotices notices, RateLimiter limiter, AuditLog audit,
			JdbcClient jdbc, Clock clock) {
		this.access = access;
		this.ledger = ledger;
		this.notices = notices;
		this.limiter = limiter;
		this.audit = audit;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	// --- record ---------------------------------------------------------------------------------------

	public ManualPaymentView record(CurrentUser user, UUID schoolId, ManualPaymentRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_RECORD);
		this.limiter.consume("fee-payment-record-user", user.userId().toString(), 200, Duration.ofHours(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		if (r.amountMinor() == null || r.amountMinor() <= 0 || r.amountMinor() > MAX_AMOUNT_MINOR) {
			throw ApiException.badRequest("fee.amount_invalid");
		}
		LocalDate today = this.access.today(schoolId);
		if (r.receivedOn() == null || r.receivedOn().isAfter(today) || r.receivedOn().isBefore(today.minusDays(366))) {
			throw ApiException.badRequest("fee.received_on_invalid");
		}
		String reference = reference(r.reference());
		this.access.requireSchoolStudent(schoolId, r.studentId());
		String currency = this.access.currency(schoolId);
		// the session row stays locked until the payment is written: a closing running at the same moment either counts this cash or
		// is finished first, and then the cash joins no session
		OpenSession cashSession = (r.method() == ManualPaymentMethod.CASH) ? openSession(schoolId, user.userId(), currency) : null;
		boolean atOnce = cashSession != null && r.receivedOn().equals(today) && countsAtOnce(schoolId, today, cashSession, r.amountMinor());
		UUID sessionId = (cashSession != null) ? cashSession.id() : null;
		long open;
		if (r.invoiceId() != null) {
			InvoiceTarget invoice = this.jdbc.sql("select student_id, currency_code, status from invoices where id = :id and school_id = :s")
				.param("id", r.invoiceId())
				.param("s", schoolId)
				.query((rs, i) -> new InvoiceTarget(Rows.uuid(rs, "student_id"), rs.getString("currency_code").trim(), rs.getString("status")))
				.optional()
				.filter((t) -> t.studentId().equals(r.studentId()))
				.orElseThrow(() -> ApiException.notFound("fee.invoice_not_found"));
			if (!InvoiceRows.OPEN.stream().map(Enum::name).toList().contains(invoice.status()) || !invoice.currency().equals(currency)) {
				throw ApiException.conflict("fee.invoice_not_payable");
			}
		}
		// one list, read once: what is locked, checked and (for cash counted at once) allocated is the same set of invoices
		List<UUID> targets = (r.invoiceId() != null) ? List.of(r.invoiceId())
				: this.ledger.openInvoices(schoolId, r.studentId(), currency);
		if (atOnce) {
			// it is allocated in this transaction: nobody else may pay these invoices in between
			this.ledger.lockInvoices(targets);
		}
		open = targets.stream().mapToLong(this.ledger::openOn).sum() - pending(schoolId, r.studentId(), r.invoiceId());
		boolean allowCredit = Boolean.TRUE.equals(r.allowCredit());
		if (r.amountMinor() > Math.max(0, open) && !allowCredit) {
			throw ApiException.conflict("fee.amount_exceeds_balance");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into manual_payments (id, school_id, student_id, invoice_id, method, amount_minor, currency_code, received_on, reference,
				                             allow_credit, recorded_by, recorded_at, cash_session_id, requires_second_approval)
				values (:id, :s, :st, :inv, :method, :amount, :c, :on, :ref, :credit, :by, :at, :session, :second)""")
			.param("id", id)
			.param("s", schoolId)
			.param("st", r.studentId())
			.param("inv", r.invoiceId())
			.param("method", r.method().name())
			.param("amount", r.amountMinor())
			.param("c", currency)
			.param("on", r.receivedOn())
			.param("ref", reference)
			.param("credit", allowCredit)
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("session", sessionId)
			.param("second", !atOnce)
			.update();
		this.audit.record(AuditEntry.of("fees.manual_payment.record", AuditOutcome.SUCCESS)
			.target("manual_payment", id)
			.school(schoolId)
			.metadata("studentId", r.studentId().toString())
			.metadata("invoiceId", (r.invoiceId() != null) ? r.invoiceId().toString() : null)
			.metadata("method", r.method().name())
			.metadata("allowCredit", allowCredit)
			.metadata("cashSessionId", (sessionId != null) ? sessionId.toString() : null));
		if (atOnce) {
			count(user, schoolId, new Locked(id, r.studentId(), r.invoiceId(), r.method(), r.amountMinor(), currency,
					ManualPaymentStatus.PENDING, user.userId()), VerificationMode.CASH_SESSION, targets);
		}
		return view(schoolId, id);
	}

	private record OpenSession(UUID id, Instant openedAt) {
	}

	/** The recorder's open cash session at the school in this currency, locked until the transaction ends; null when there is none. */
	private OpenSession openSession(UUID schoolId, UUID cashierId, String currency) {
		return this.jdbc.sql("""
				select id, opened_at from cash_sessions
				where school_id = :s and cashier_id = :u and status = 'OPEN' and currency_code = :c
				for update""")
			.param("s", schoolId)
			.param("u", cashierId)
			.param("c", currency)
			.query((rs, i) -> new OpenSession(Rows.uuid(rs, "id"), Rows.instant(rs, "opened_at")))
			.optional()
			.orElse(null);
	}

	/**
	 * Whether cash of an open session (and dated today) counts without a second person: below the school's threshold, in a session opened on the
	 * school's today, and the session's total counted at once (voided ones included) stays within the school's limit. Both settings
	 * are 0 by default. The session row is locked, so two payments cannot both take the last of the limit.
	 */
	private boolean countsAtOnce(UUID schoolId, LocalDate today, OpenSession session, long amount) {
		long limit = this.access.settings().cashSessionAtOnceLimit(schoolId);
		if (amount >= this.access.settings().cashApprovalThreshold(schoolId) || amount > limit
				|| !this.access.dateAt(schoolId, session.openedAt()).equals(today)) {
			return false;
		}
		long counted = this.jdbc.sql("""
				select coalesce(sum(amount_minor), 0) from manual_payments
				where cash_session_id = :id and not requires_second_approval""")
			.param("id", session.id())
			.query(Long.class)
			.single();
		return counted + amount <= limit;
	}

	private record InvoiceTarget(UUID studentId, String currency, String status) {
	}

	/** What is already recorded and waiting for this student (for this invoice, or for any invoice when {@code invoiceId} is null). */
	private long pending(UUID schoolId, UUID studentId, UUID invoiceId) {
		return this.jdbc.sql("select coalesce(sum(amount_minor), 0) from manual_payments where school_id = :s and student_id = :st "
				+ "and status = 'PENDING'" + ((invoiceId != null) ? " and invoice_id = :inv" : ""))
			.paramSource(new org.springframework.jdbc.core.namedparam.MapSqlParameterSource("s", schoolId).addValue("st", studentId)
				.addValue("inv", invoiceId))
			.query(Long.class)
			.single();
	}

	/** A cheque or slip number: trimmed, control characters refused, at most 60 characters; blank is none. */
	private static String reference(String reference) {
		if (reference == null || reference.isBlank()) {
			return null;
		}
		String trimmed = reference.strip();
		if (trimmed.length() > 60 || trimmed.codePoints().anyMatch((c) -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) {
			throw ApiException.badRequest("fee.reference_invalid");
		}
		return trimmed;
	}

	// --- verify, reject, void -------------------------------------------------------------------------

	public ManualPaymentView verify(CurrentUser user, UUID schoolId, UUID paymentId) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		Locked row = lock(schoolId, paymentId);
		if (row.status() != ManualPaymentStatus.PENDING) {
			throw ApiException.conflict("fee.manual_payment_state");
		}
		DecisionMode mode = secondPerson(schoolId, row.recordedBy(), user.userId());
		count(user, schoolId, row, VerificationMode.valueOf(mode.name()),
				(row.invoiceId() != null) ? List.of(row.invoiceId())
						: this.ledger.openInvoices(schoolId, row.studentId(), row.currency()));
		return view(schoolId, paymentId);
	}

	/**
	 * Makes a PENDING payment count: VERIFIED, allocated, any rest kept as a credit, the invoices settled from their totals and the
	 * receipt issued, in the caller's transaction.
	 */
	private void count(CurrentUser user, UUID schoolId, Locked row, VerificationMode mode, List<UUID> order) {
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update manual_payments set status = 'VERIFIED', verified_by = :by, verified_at = :at, verification_mode = :mode,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(now))
			.param("mode", mode.name())
			.param("id", row.id())
			.update();
		Applied applied = this.ledger.apply(new Money(schoolId, row.studentId(), null, row.id(), null, ReceiptMethod.valueOf(row.method().name()),
				row.amount(), row.currency(), user.userId()), order, null);
		this.audit.record(AuditEntry.of("fees.manual_payment.verify", AuditOutcome.SUCCESS)
			.target("manual_payment", row.id())
			.school(schoolId)
			.metadata("receiptId", applied.receiptId().toString())
			.metadata("verificationMode", mode.name())
			.metadata("flagged", mode == VerificationMode.SINGLE_PERSON)
			.metadata("credit", applied.creditMinor() > 0));
		this.notices.issued(applied.receiptId());
	}

	public ManualPaymentView reject(CurrentUser user, UUID schoolId, UUID paymentId, RejectRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		RejectionReason reason = r.reasonCode();
		Locked row = lock(schoolId, paymentId);
		if (row.status() != ManualPaymentStatus.PENDING) {
			throw ApiException.conflict("fee.manual_payment_state");
		}
		DecisionMode mode = secondPerson(schoolId, row.recordedBy(), user.userId());
		this.jdbc.sql("""
				update manual_payments set status = 'REJECTED', rejected_by = :by, rejected_at = :at, rejection_code = :code,
				       rejection_mode = :mode, updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("code", reason.name())
			.param("mode", mode.name())
			.param("id", paymentId)
			.update();
		this.audit.record(AuditEntry.of("fees.manual_payment.reject", AuditOutcome.SUCCESS)
			.target("manual_payment", paymentId)
			.school(schoolId)
			.metadata("reasonCode", reason.name())
			.metadata("rejectionMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, paymentId);
	}

	public ManualPaymentView voidPayment(CurrentUser user, UUID schoolId, UUID paymentId, VoidRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VOID);
		decideLimit(user);
		VoidReason reason = r.reasonCode();
		Locked row = lock(schoolId, paymentId);
		if (row.status() != ManualPaymentStatus.VERIFIED) {
			throw ApiException.conflict("fee.manual_payment_state");
		}
		DecisionMode mode = secondPerson(schoolId, row.recordedBy(), user.userId());
		Instant now = this.clock.instant();
		this.ledger.reverseManual(paymentId, user.userId());
		this.jdbc.sql("""
				update manual_payments set status = 'VOIDED', voided_by = :by, voided_at = :at, void_reason_code = :code, void_mode = :mode,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(now))
			.param("code", reason.name())
			.param("mode", mode.name())
			.param("id", paymentId)
			.update();
		UUID receiptId = this.jdbc.sql("""
				update receipts set status = 'VOIDED', voided_at = :at, voided_by = :by, void_reason_code = :code
				where manual_payment_id = :id and status = 'ISSUED' returning id""")
			.param("at", java.sql.Timestamp.from(now))
			.param("by", user.userId())
			.param("code", reason.name())
			.param("id", paymentId)
			.query(UUID.class)
			.optional()
			.orElse(null);
		this.audit.record(AuditEntry.of("fees.manual_payment.void", AuditOutcome.SUCCESS)
			.target("manual_payment", paymentId)
			.school(schoolId)
			.metadata("receiptId", (receiptId != null) ? receiptId.toString() : null)
			.metadata("reasonCode", reason.name())
			.metadata("voidMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, paymentId);
	}

	private void decideLimit(CurrentUser user) {
		this.limiter.consume("fee-payment-decide-user", user.userId().toString(), 200, Duration.ofHours(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
	}

	/**
	 * The two-person rule of money: a person other than the recorder, or the recorder only in the school's single-person mode
	 * (flagged). 403 {@code fee.second_person_required} otherwise.
	 */
	private DecisionMode secondPerson(UUID schoolId, UUID recordedBy, UUID actor) {
		return this.access.moneyDecision(schoolId, recordedBy, actor);
	}

	private record Locked(UUID id, UUID studentId, UUID invoiceId, ManualPaymentMethod method, long amount, String currency,
			ManualPaymentStatus status, UUID recordedBy) {
	}

	private Locked lock(UUID schoolId, UUID paymentId) {
		return this.jdbc.sql("""
				select id, student_id, invoice_id, method, amount_minor, currency_code, status, recorded_by from manual_payments
				where id = :id and school_id = :s for update""")
			.param("id", paymentId)
			.param("s", schoolId)
			.query((rs, i) -> new Locked(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "invoice_id"),
					ManualPaymentMethod.valueOf(rs.getString("method")), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
					ManualPaymentStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "recorded_by")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.manual_payment_not_found"));
	}

	// --- reads ----------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<ManualPaymentView> list(CurrentUser user, UUID schoolId, ManualPaymentStatus status, UUID studentId,
			UUID cashSessionId, String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		StringBuilder where = new StringBuilder(" where m.school_id = :s");
		org.springframework.jdbc.core.namedparam.MapSqlParameterSource params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
			.addValue("s", schoolId)
			.addValue("limit", size + 1);
		if (status != null) {
			where.append(" and m.status = :status");
			params.addValue("status", status.name());
		}
		if (studentId != null) {
			where.append(" and m.student_id = :st");
			params.addValue("st", studentId);
		}
		if (cashSessionId != null) {
			where.append(" and m.cash_session_id = :session");
			params.addValue("session", cashSessionId);
		}
		if (after != null) {
			where.append(" and m.id < :after");
			params.addValue("after", after);
		}
		List<ManualPaymentView> rows = this.jdbc.sql(SELECT + where + " order by m.id desc limit :limit")
			.paramSource(params)
			.query(ManualPaymentService::map)
			.list();
		return FeePaging.page(rows, size, ManualPaymentView::id);
	}

	@Transactional(readOnly = true)
	public ManualPaymentView get(CurrentUser user, UUID schoolId, UUID paymentId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, paymentId);
	}

	private ManualPaymentView view(UUID schoolId, UUID paymentId) {
		return this.jdbc.sql(SELECT + " where m.id = :id and m.school_id = :s")
			.param("id", paymentId)
			.param("s", schoolId)
			.query(ManualPaymentService::map)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.manual_payment_not_found"));
	}

	private static ManualPaymentView map(ResultSet rs, int i) throws SQLException {
		String verificationCode = rs.getString("verification_mode");
		VerificationMode verification = (verificationCode != null) ? VerificationMode.valueOf(verificationCode) : null;
		DecisionMode rejection = mode(rs.getString("rejection_mode"));
		DecisionMode voidMode = mode(rs.getString("void_mode"));
		String rejectionCode = rs.getString("rejection_code");
		String voidCode = rs.getString("void_reason_code");
		boolean single = verification == VerificationMode.SINGLE_PERSON || rejection == DecisionMode.SINGLE_PERSON
				|| voidMode == DecisionMode.SINGLE_PERSON;
		return new ManualPaymentView(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getString("student_name"),
				Rows.uuid(rs, "invoice_id"), rs.getString("invoice_number"), ManualPaymentMethod.valueOf(rs.getString("method")),
				rs.getLong("amount_minor"), rs.getString("currency_code").trim(), Rows.date(rs, "received_on"), rs.getString("reference"),
				rs.getBoolean("allow_credit"), ManualPaymentStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "recorded_by"),
				rs.getString("recorder_name"), Rows.instant(rs, "recorded_at"), Rows.uuid(rs, "verified_by"),
				rs.getString("verifier_name"), Rows.instant(rs, "verified_at"), verification, Rows.uuid(rs, "rejected_by"),
				rs.getString("rejecter_name"), Rows.instant(rs, "rejected_at"),
				(rejectionCode != null) ? RejectionReason.valueOf(rejectionCode) : null, Rows.uuid(rs, "voided_by"),
				rs.getString("voider_name"), Rows.instant(rs, "voided_at"), (voidCode != null) ? VoidReason.valueOf(voidCode) : null, voidMode,
				Rows.uuid(rs, "receipt_id"), single, Rows.uuid(rs, "cash_session_id"));
	}

	private static DecisionMode mode(String value) {
		return (value != null) ? DecisionMode.valueOf(value) : null;
	}

}
