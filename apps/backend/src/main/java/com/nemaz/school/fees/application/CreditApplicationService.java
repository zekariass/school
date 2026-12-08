package com.nemaz.school.fees.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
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
import com.nemaz.school.fees.application.CreditLedger.Use;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationStatus;
import com.nemaz.school.fees.application.FeeCreditModels.CreditApplicationView;
import com.nemaz.school.fees.application.FeeCreditModels.CreditPendingCount;
import com.nemaz.school.fees.application.FeeCreditModels.CreditRejectRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditRejectionReason;
import com.nemaz.school.fees.application.FeeCreditModels.CreditVoidReason;
import com.nemaz.school.fees.application.FeeCreditModels.CreditVoidRequest;
import com.nemaz.school.fees.application.FeePaymentModels.DecisionMode;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A student's credit applied to a later invoice (owner decision D47), with the two-person rule of money:
 * <ul>
 * <li><b>Request</b> ({@code school.fees.record}, the bursar): one open invoice of the same student, school and currency, an amount
 * at most what the credit has free (its balance less what pending applications and returns hold) and at most what is open on the
 * invoice (less what pending manual payments and applications of that invoice hold). PENDING: nothing moves.</li>
 * <li><b>Approve</b> or <b>reject</b> ({@code school.fees.verify}): by <b>a person other than the requester</b>; only the school's
 * {@code fees.single_person_mode} lets the requester decide, flagged in the row and the audit. Approving checks the credit and the
 * invoice again under their locks and pays the invoice from the credit ({@link CreditLedger#apply}).</li>
 * <li><b>Void</b> ({@code school.fees.void}): an APPLIED credit, by a person other than the requester (same exception), with a
 * reason code: negative allocations, the credit restored, the invoice settled again. History stays.</li>
 * </ul>
 * No receipt is issued: a receipt records money the school received, and this money was received (and receipted, as a CREDIT
 * line) when the credit arose; the application row with its allocations is the record of the use. Every step is rate limited
 * per person (failing closed). Audit rows carry ids, codes and flags: never an amount or a name.
 */
@Service
@Transactional
public class CreditApplicationService {

	static final long MAX_AMOUNT_MINOR = 1_000_000_000_000L;

	private static final String SELECT = """
			select a.*, u.display_name as student_name, r.display_name as requester_name, i.invoice_number,
			       ap.display_name as approver_name, rj.display_name as rejecter_name, vd.display_name as voider_name
			from fee_credit_applications a join users u on u.id = a.student_id join users r on r.id = a.requested_by
			join invoices i on i.id = a.invoice_id
			left join users ap on ap.id = a.approved_by left join users rj on rj.id = a.rejected_by
			left join users vd on vd.id = a.voided_by""";

	private final FeeAccess access;

	private final CreditLedger credits;

	private final FeeCreditNotices notices;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	private final java.time.Clock clock;

	CreditApplicationService(FeeAccess access, CreditLedger credits, FeeCreditNotices notices, RateLimiter limiter, AuditLog audit,
			JdbcClient jdbc, java.time.Clock clock) {
		this.access = access;
		this.credits = credits;
		this.notices = notices;
		this.limiter = limiter;
		this.audit = audit;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	// --- request --------------------------------------------------------------------------------------

	public CreditApplicationView request(CurrentUser user, UUID schoolId, CreditApplicationRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_RECORD);
		this.limiter.consume("fee-credit-record-user", user.userId().toString(), 200, Duration.ofHours(1), ManualPaymentService.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		if (r.amountMinor() == null || r.amountMinor() <= 0 || r.amountMinor() > MAX_AMOUNT_MINOR) {
			throw ApiException.badRequest("fee.amount_invalid");
		}
		this.access.requireSchoolStudent(schoolId, r.studentId());
		String currency = this.access.currency(schoolId);
		record Target(UUID studentId, String currency, String status) {
		}
		Target invoice = this.jdbc.sql("select student_id, currency_code, status from invoices where id = :id and school_id = :s")
			.param("id", r.invoiceId())
			.param("s", schoolId)
			.query((rs, i) -> new Target(Rows.uuid(rs, "student_id"), rs.getString("currency_code").trim(), rs.getString("status")))
			.optional()
			.filter((t) -> t.studentId().equals(r.studentId()))
			.orElseThrow(() -> ApiException.notFound("fee.invoice_not_found"));
		if (!InvoiceRows.OPEN.stream().map(Enum::name).toList().contains(invoice.status()) || !invoice.currency().equals(currency)) {
			throw ApiException.conflict("fee.invoice_not_payable");
		}
		long free = this.credits.balance(schoolId, r.studentId(), currency) - this.credits.pendingHeld(schoolId, r.studentId(), currency);
		if (r.amountMinor() > free) {
			throw ApiException.conflict("fee.credit_insufficient");
		}
		if (r.amountMinor() > this.credits.openAfterPending(r.invoiceId())) {
			throw ApiException.conflict("fee.credit_more_than_open");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into fee_credit_applications (id, school_id, student_id, invoice_id, amount_minor, currency_code, requested_by,
				                                     requested_at)
				values (:id, :s, :st, :inv, :amount, :c, :by, :at)""")
			.param("id", id)
			.param("s", schoolId)
			.param("st", r.studentId())
			.param("inv", r.invoiceId())
			.param("amount", r.amountMinor())
			.param("c", currency)
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.update();
		this.audit.record(AuditEntry.of("fees.credit_application.request", AuditOutcome.SUCCESS)
			.target("fee_credit_application", id)
			.school(schoolId)
			.metadata("studentId", r.studentId().toString())
			.metadata("invoiceId", r.invoiceId().toString()));
		return view(schoolId, id);
	}

	// --- approve, reject, void ------------------------------------------------------------------------

	public CreditApplicationView approve(CurrentUser user, UUID schoolId, UUID applicationId) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		Locked row = lock(schoolId, applicationId);
		if (row.status() != CreditApplicationStatus.PENDING) {
			throw ApiException.conflict("fee.credit_application_state");
		}
		DecisionMode mode = this.access.moneyDecision(schoolId, row.requestedBy(), user.userId());
		this.credits.apply(new Use(applicationId, schoolId, row.studentId(), row.invoiceId(), row.amount(), row.currency(), user.userId()));
		this.jdbc.sql("""
				update fee_credit_applications set status = 'APPLIED', approved_by = :by, approved_at = :at, approval_mode = :mode,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("mode", mode.name())
			.param("id", applicationId)
			.update();
		this.audit.record(AuditEntry.of("fees.credit_application.approve", AuditOutcome.SUCCESS)
			.target("fee_credit_application", applicationId)
			.school(schoolId)
			.metadata("invoiceId", row.invoiceId().toString())
			.metadata("approvalMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		this.notices.applied(schoolId, row.studentId(), applicationId);
		return view(schoolId, applicationId);
	}

	public CreditApplicationView reject(CurrentUser user, UUID schoolId, UUID applicationId, CreditRejectRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		CreditRejectionReason reason = r.reasonCode();
		Locked row = lock(schoolId, applicationId);
		if (row.status() != CreditApplicationStatus.PENDING) {
			throw ApiException.conflict("fee.credit_application_state");
		}
		DecisionMode mode = this.access.moneyDecision(schoolId, row.requestedBy(), user.userId());
		this.jdbc.sql("""
				update fee_credit_applications set status = 'REJECTED', rejected_by = :by, rejected_at = :at, rejection_code = :code,
				       rejection_mode = :mode, updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("code", reason.name())
			.param("mode", mode.name())
			.param("id", applicationId)
			.update();
		this.audit.record(AuditEntry.of("fees.credit_application.reject", AuditOutcome.SUCCESS)
			.target("fee_credit_application", applicationId)
			.school(schoolId)
			.metadata("reasonCode", reason.name())
			.metadata("rejectionMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, applicationId);
	}

	public CreditApplicationView voidApplication(CurrentUser user, UUID schoolId, UUID applicationId, CreditVoidRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VOID);
		decideLimit(user);
		CreditVoidReason reason = r.reasonCode();
		Locked row = lock(schoolId, applicationId);
		if (row.status() != CreditApplicationStatus.APPLIED) {
			throw ApiException.conflict("fee.credit_application_state");
		}
		DecisionMode mode = this.access.moneyDecision(schoolId, row.requestedBy(), user.userId());
		this.credits.reverseApplication(applicationId, user.userId());
		this.jdbc.sql("""
				update fee_credit_applications set status = 'VOIDED', voided_by = :by, voided_at = :at, void_reason_code = :code,
				       void_mode = :mode, updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("code", reason.name())
			.param("mode", mode.name())
			.param("id", applicationId)
			.update();
		this.audit.record(AuditEntry.of("fees.credit_application.void", AuditOutcome.SUCCESS)
			.target("fee_credit_application", applicationId)
			.school(schoolId)
			.metadata("invoiceId", row.invoiceId().toString())
			.metadata("reasonCode", reason.name())
			.metadata("voidMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, applicationId);
	}

	private void decideLimit(CurrentUser user) {
		this.limiter.consume("fee-credit-decide-user", user.userId().toString(), 200, Duration.ofHours(1), ManualPaymentService.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
	}

	private record Locked(UUID id, UUID studentId, UUID invoiceId, long amount, String currency, CreditApplicationStatus status,
			UUID requestedBy) {
	}

	private Locked lock(UUID schoolId, UUID applicationId) {
		return this.jdbc.sql("""
				select id, student_id, invoice_id, amount_minor, currency_code, status, requested_by from fee_credit_applications
				where id = :id and school_id = :s for update""")
			.param("id", applicationId)
			.param("s", schoolId)
			.query((rs, i) -> new Locked(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), Rows.uuid(rs, "invoice_id"),
					rs.getLong("amount_minor"), rs.getString("currency_code").trim(), CreditApplicationStatus.valueOf(rs.getString("status")),
					Rows.uuid(rs, "requested_by")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.credit_application_not_found"));
	}

	// --- reads ----------------------------------------------------------------------------------------

	/** How many uses and returns wait for a second person: the sizes of the two PENDING queues. */
	@Transactional(readOnly = true)
	public CreditPendingCount pendingCount(CurrentUser user, UUID schoolId) {
		this.access.requireRead(user, schoolId);
		return this.jdbc.sql("""
				select (select count(*) from fee_credit_applications where school_id = :s and status = 'PENDING') as uses,
				       (select count(*) from fee_credit_returns where school_id = :s and status = 'PENDING') as returns""")
			.param("s", schoolId)
			.query((rs, i) -> new CreditPendingCount(rs.getInt("uses"), rs.getInt("returns")))
			.single();
	}

	@Transactional(readOnly = true)
	public CursorPage<CreditApplicationView> list(CurrentUser user, UUID schoolId, CreditApplicationStatus status, UUID studentId,
			String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		StringBuilder where = new StringBuilder(" where a.school_id = :s");
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("s", schoolId).addValue("limit", size + 1);
		if (status != null) {
			where.append(" and a.status = :status");
			params.addValue("status", status.name());
		}
		if (studentId != null) {
			where.append(" and a.student_id = :st");
			params.addValue("st", studentId);
		}
		if (after != null) {
			where.append(" and a.id < :after");
			params.addValue("after", after);
		}
		List<CreditApplicationView> rows = this.jdbc.sql(SELECT + where + " order by a.id desc limit :limit")
			.paramSource(params)
			.query(CreditApplicationService::map)
			.list();
		return FeePaging.page(rows, size, CreditApplicationView::id);
	}

	@Transactional(readOnly = true)
	public CreditApplicationView get(CurrentUser user, UUID schoolId, UUID applicationId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, applicationId);
	}

	private CreditApplicationView view(UUID schoolId, UUID applicationId) {
		return this.jdbc.sql(SELECT + " where a.id = :id and a.school_id = :s")
			.param("id", applicationId)
			.param("s", schoolId)
			.query(CreditApplicationService::map)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.credit_application_not_found"));
	}

	private static CreditApplicationView map(ResultSet rs, int i) throws SQLException {
		DecisionMode approval = mode(rs.getString("approval_mode"));
		DecisionMode rejection = mode(rs.getString("rejection_mode"));
		DecisionMode voidMode = mode(rs.getString("void_mode"));
		String rejectionCode = rs.getString("rejection_code");
		String voidCode = rs.getString("void_reason_code");
		boolean single = approval == DecisionMode.SINGLE_PERSON || rejection == DecisionMode.SINGLE_PERSON
				|| voidMode == DecisionMode.SINGLE_PERSON;
		Instant requestedAt = Rows.instant(rs, "requested_at");
		return new CreditApplicationView(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getString("student_name"),
				Rows.uuid(rs, "invoice_id"), rs.getString("invoice_number"), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
				CreditApplicationStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "requested_by"), rs.getString("requester_name"),
				requestedAt, Rows.uuid(rs, "approved_by"), Rows.instant(rs, "approved_at"), approval, Rows.uuid(rs, "rejected_by"),
				Rows.instant(rs, "rejected_at"), (rejectionCode != null) ? CreditRejectionReason.valueOf(rejectionCode) : null, rejection,
				Rows.uuid(rs, "voided_by"), Rows.instant(rs, "voided_at"), (voidCode != null) ? CreditVoidReason.valueOf(voidCode) : null,
				voidMode, single,
				rs.getString("approver_name"), rs.getString("rejecter_name"), rs.getString("voider_name"));
	}

	static DecisionMode mode(String value) {
		return (value != null) ? DecisionMode.valueOf(value) : null;
	}

}
