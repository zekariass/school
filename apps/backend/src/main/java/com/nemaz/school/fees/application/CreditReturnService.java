package com.nemaz.school.fees.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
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
import com.nemaz.school.fees.application.FeeCreditModels.CreditRejectRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditRejectionReason;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnMethod;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnRequest;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnStatus;
import com.nemaz.school.fees.application.FeeCreditModels.CreditReturnView;
import com.nemaz.school.fees.application.FeeCreditModels.CreditVoidReason;
import com.nemaz.school.fees.application.FeeCreditModels.CreditVoidRequest;
import com.nemaz.school.fees.application.FeePaymentModels.DecisionMode;
import com.nemaz.school.system.RateLimiter;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A student's credit returned to the family (owner decision D47): the money goes back <b>outside the system</b> (mobile money, a
 * bank transfer, a cheque, cash) and the school records it, with the two-person rule of money:
 * <ul>
 * <li><b>Record</b> ({@code school.fees.record}, the bursar): the method, the amount (at most what the credit has free), the day it
 * was returned (the school's today or up to a year back) and the reference (the transfer, mobile-money or cheque number; required
 * unless cash). PENDING: the credit is not reduced yet. A recorded return is never edited.</li>
 * <li><b>Verify</b> or <b>reject</b> ({@code school.fees.verify}): by <b>a person other than the recorder</b> (the school's
 * single-person mode is the only exception, flagged). Verifying checks the credit again under its lock and reduces it by a
 * negative RETURNED row ({@link CreditLedger#returnCredit}).</li>
 * <li><b>Void</b> ({@code school.fees.void}): a VERIFIED return (the transfer failed, an error), by a person other than the
 * recorder (same exception), with a reason code: a REVERSAL restores the credit. History stays.</li>
 * </ul>
 * No name, account or phone number of the person who received the money is stored. Audit rows carry ids, codes and flags: never
 * an amount, a name or the reference.
 */
@Service
@Transactional
public class CreditReturnService {

	private static final String SELECT = """
			select c.*, u.display_name as student_name, r.display_name as recorder_name,
			       vf.display_name as verifier_name, rj.display_name as rejecter_name, vd.display_name as voider_name
			from fee_credit_returns c join users u on u.id = c.student_id join users r on r.id = c.recorded_by
			left join users vf on vf.id = c.verified_by left join users rj on rj.id = c.rejected_by
			left join users vd on vd.id = c.voided_by""";

	private final FeeAccess access;

	private final CreditLedger credits;

	private final FeeCreditNotices notices;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	private final Clock clock;

	CreditReturnService(FeeAccess access, CreditLedger credits, FeeCreditNotices notices, RateLimiter limiter, AuditLog audit,
			JdbcClient jdbc, Clock clock) {
		this.access = access;
		this.credits = credits;
		this.notices = notices;
		this.limiter = limiter;
		this.audit = audit;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	// --- record ---------------------------------------------------------------------------------------

	public CreditReturnView record(CurrentUser user, UUID schoolId, CreditReturnRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_RECORD);
		this.limiter.consume("fee-credit-record-user", user.userId().toString(), 200, Duration.ofHours(1),
				ManualPaymentService.RATE_CODE, RateLimiter.FailureMode.CLOSED);
		if (r.amountMinor() == null || r.amountMinor() <= 0 || r.amountMinor() > CreditApplicationService.MAX_AMOUNT_MINOR) {
			throw ApiException.badRequest("fee.amount_invalid");
		}
		LocalDate today = this.access.today(schoolId);
		if (r.returnedOn() == null || r.returnedOn().isAfter(today) || r.returnedOn().isBefore(today.minusDays(366))) {
			throw ApiException.badRequest("fee.returned_on_invalid");
		}
		String reference = reference(r.reference());
		if (reference == null && r.method() != CreditReturnMethod.CASH) {
			throw ApiException.badRequest("fee.reference_required");
		}
		this.access.requireSchoolStudent(schoolId, r.studentId());
		String currency = this.access.currency(schoolId);
		long free = this.credits.balance(schoolId, r.studentId(), currency) - this.credits.pendingHeld(schoolId, r.studentId(), currency);
		if (r.amountMinor() > free) {
			throw ApiException.conflict("fee.credit_insufficient");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into fee_credit_returns (id, school_id, student_id, method, amount_minor, currency_code, returned_on, reference,
				                                recorded_by, recorded_at)
				values (:id, :s, :st, :method, :amount, :c, :on, :ref, :by, :at)""")
			.param("id", id)
			.param("s", schoolId)
			.param("st", r.studentId())
			.param("method", r.method().name())
			.param("amount", r.amountMinor())
			.param("c", currency)
			.param("on", r.returnedOn())
			.param("ref", reference)
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.update();
		this.audit.record(AuditEntry.of("fees.credit_return.record", AuditOutcome.SUCCESS)
			.target("fee_credit_return", id)
			.school(schoolId)
			.metadata("studentId", r.studentId().toString())
			.metadata("method", r.method().name()));
		return view(schoolId, id);
	}

	/** A transfer, mobile-money or cheque number: trimmed, control and format characters refused, at most 60; blank is none. */
	private static String reference(String reference) {
		if (reference == null || reference.isBlank()) {
			return null;
		}
		String trimmed = reference.strip();
		if (trimmed.length() > 60
				|| trimmed.codePoints().anyMatch((c) -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)) {
			throw ApiException.badRequest("fee.reference_invalid");
		}
		return trimmed;
	}

	// --- verify, reject, void -------------------------------------------------------------------------

	public CreditReturnView verify(CurrentUser user, UUID schoolId, UUID returnId) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		Locked row = lock(schoolId, returnId);
		if (row.status() != CreditReturnStatus.PENDING) {
			throw ApiException.conflict("fee.credit_return_state");
		}
		DecisionMode mode = this.access.moneyDecision(schoolId, row.recordedBy(), user.userId());
		this.credits.returnCredit(returnId, schoolId, row.studentId(), row.amount(), row.currency(), user.userId());
		this.jdbc.sql("""
				update fee_credit_returns set status = 'VERIFIED', verified_by = :by, verified_at = :at, verification_mode = :mode,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("mode", mode.name())
			.param("id", returnId)
			.update();
		this.audit.record(AuditEntry.of("fees.credit_return.verify", AuditOutcome.SUCCESS)
			.target("fee_credit_return", returnId)
			.school(schoolId)
			.metadata("verificationMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		this.notices.returned(schoolId, row.studentId(), returnId);
		return view(schoolId, returnId);
	}

	public CreditReturnView reject(CurrentUser user, UUID schoolId, UUID returnId, CreditRejectRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VERIFY);
		decideLimit(user);
		CreditRejectionReason reason = r.reasonCode();
		Locked row = lock(schoolId, returnId);
		if (row.status() != CreditReturnStatus.PENDING) {
			throw ApiException.conflict("fee.credit_return_state");
		}
		DecisionMode mode = this.access.moneyDecision(schoolId, row.recordedBy(), user.userId());
		this.jdbc.sql("""
				update fee_credit_returns set status = 'REJECTED', rejected_by = :by, rejected_at = :at, rejection_code = :code,
				       rejection_mode = :mode, updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("code", reason.name())
			.param("mode", mode.name())
			.param("id", returnId)
			.update();
		this.audit.record(AuditEntry.of("fees.credit_return.reject", AuditOutcome.SUCCESS)
			.target("fee_credit_return", returnId)
			.school(schoolId)
			.metadata("reasonCode", reason.name())
			.metadata("rejectionMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, returnId);
	}

	public CreditReturnView voidReturn(CurrentUser user, UUID schoolId, UUID returnId, CreditVoidRequest r) {
		this.access.require(user, schoolId, Permissions.SCHOOL_FEES_VOID);
		decideLimit(user);
		CreditVoidReason reason = r.reasonCode();
		Locked row = lock(schoolId, returnId);
		if (row.status() != CreditReturnStatus.VERIFIED) {
			throw ApiException.conflict("fee.credit_return_state");
		}
		DecisionMode mode = this.access.moneyDecision(schoolId, row.recordedBy(), user.userId());
		this.credits.reverseReturn(returnId, user.userId());
		this.jdbc.sql("""
				update fee_credit_returns set status = 'VOIDED', voided_by = :by, voided_at = :at, void_reason_code = :code,
				       void_mode = :mode, updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("code", reason.name())
			.param("mode", mode.name())
			.param("id", returnId)
			.update();
		this.audit.record(AuditEntry.of("fees.credit_return.void", AuditOutcome.SUCCESS)
			.target("fee_credit_return", returnId)
			.school(schoolId)
			.metadata("reasonCode", reason.name())
			.metadata("voidMode", mode.name())
			.metadata("flagged", mode == DecisionMode.SINGLE_PERSON));
		return view(schoolId, returnId);
	}

	private void decideLimit(CurrentUser user) {
		this.limiter.consume("fee-credit-decide-user", user.userId().toString(), 200, Duration.ofHours(1),
				ManualPaymentService.RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	private record Locked(UUID id, UUID studentId, long amount, String currency, CreditReturnStatus status, UUID recordedBy) {
	}

	private Locked lock(UUID schoolId, UUID returnId) {
		return this.jdbc.sql("""
				select id, student_id, amount_minor, currency_code, status, recorded_by from fee_credit_returns
				where id = :id and school_id = :s for update""")
			.param("id", returnId)
			.param("s", schoolId)
			.query((rs, i) -> new Locked(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getLong("amount_minor"),
					rs.getString("currency_code").trim(), CreditReturnStatus.valueOf(rs.getString("status")), Rows.uuid(rs, "recorded_by")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.credit_return_not_found"));
	}

	// --- reads ----------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<CreditReturnView> list(CurrentUser user, UUID schoolId, CreditReturnStatus status, UUID studentId, String cursor,
			Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		UUID after = FeePaging.after(cursor);
		StringBuilder where = new StringBuilder(" where c.school_id = :s");
		MapSqlParameterSource params = new MapSqlParameterSource().addValue("s", schoolId).addValue("limit", size + 1);
		if (status != null) {
			where.append(" and c.status = :status");
			params.addValue("status", status.name());
		}
		if (studentId != null) {
			where.append(" and c.student_id = :st");
			params.addValue("st", studentId);
		}
		if (after != null) {
			where.append(" and c.id < :after");
			params.addValue("after", after);
		}
		List<CreditReturnView> rows = this.jdbc.sql(SELECT + where + " order by c.id desc limit :limit")
			.paramSource(params)
			.query(CreditReturnService::map)
			.list();
		return FeePaging.page(rows, size, CreditReturnView::id);
	}

	@Transactional(readOnly = true)
	public CreditReturnView get(CurrentUser user, UUID schoolId, UUID returnId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, returnId);
	}

	private CreditReturnView view(UUID schoolId, UUID returnId) {
		return this.jdbc.sql(SELECT + " where c.id = :id and c.school_id = :s")
			.param("id", returnId)
			.param("s", schoolId)
			.query(CreditReturnService::map)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.credit_return_not_found"));
	}

	private static CreditReturnView map(ResultSet rs, int i) throws SQLException {
		DecisionMode verification = CreditApplicationService.mode(rs.getString("verification_mode"));
		DecisionMode rejection = CreditApplicationService.mode(rs.getString("rejection_mode"));
		DecisionMode voidMode = CreditApplicationService.mode(rs.getString("void_mode"));
		String rejectionCode = rs.getString("rejection_code");
		String voidCode = rs.getString("void_reason_code");
		boolean single = verification == DecisionMode.SINGLE_PERSON || rejection == DecisionMode.SINGLE_PERSON
				|| voidMode == DecisionMode.SINGLE_PERSON;
		return new CreditReturnView(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getString("student_name"),
				CreditReturnMethod.valueOf(rs.getString("method")), rs.getLong("amount_minor"), rs.getString("currency_code").trim(),
				Rows.date(rs, "returned_on"), rs.getString("reference"), CreditReturnStatus.valueOf(rs.getString("status")),
				Rows.uuid(rs, "recorded_by"), rs.getString("recorder_name"), Rows.instant(rs, "recorded_at"), Rows.uuid(rs, "verified_by"),
				Rows.instant(rs, "verified_at"), verification, Rows.uuid(rs, "rejected_by"), Rows.instant(rs, "rejected_at"),
				(rejectionCode != null) ? CreditRejectionReason.valueOf(rejectionCode) : null, rejection, Rows.uuid(rs, "voided_by"),
				Rows.instant(rs, "voided_at"), (voidCode != null) ? CreditVoidReason.valueOf(voidCode) : null, voidMode, single,
				rs.getString("verifier_name"), rs.getString("rejecter_name"), rs.getString("voider_name"));
	}

}
