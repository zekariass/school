package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeeModels.CancelInvoiceRequest;
import com.nemaz.school.fees.application.FeeModels.InvoiceStatus;
import com.nemaz.school.fees.application.FeeModels.InvoiceSummary;
import com.nemaz.school.fees.application.FeeModels.InvoiceView;
import com.nemaz.school.fees.application.FeeModels.StatementTotals;
import com.nemaz.school.fees.application.FeeModels.StatementView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invoices as the school's finance staff see them ({@code school.fees.read}): the list, one invoice, a student's statement, and the
 * cancellation of an invoice that nothing was paid on ({@code school.fees.manage}, a reason code, audited). Teachers and students
 * have no way in here and see no balance anywhere; guardians read their own children's invoices through {@link GuardianFeeService}.
 * A discount shows as an amount, never with its reason.
 */
@Service
@Transactional
public class FeeInvoiceService {

	private static final String SELECT = """
			select i.id, i.invoice_number, i.student_id, u.display_name, i.currency_code, i.issue_date, i.due_date, i.subtotal_minor,
			       i.discount_minor, i.total_minor, i.amount_paid_minor, i.status, i.run_id
			from invoices i join users u on u.id = i.student_id""";

	private final FeeAccess access;

	private final InvoiceRows rows;

	private final CreditLedger credits;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	FeeInvoiceService(FeeAccess access, InvoiceRows rows, CreditLedger credits, JdbcClient jdbc, AuditLog audit) {
		this.credits = credits;
		this.access = access;
		this.rows = rows;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	public CursorPage<InvoiceSummary> list(CurrentUser user, UUID schoolId, UUID studentId, InvoiceStatus status, UUID runId,
			LocalDate dueFrom, LocalDate dueTo, String cursor, Integer limit) {
		this.access.requireRead(user, schoolId);
		int size = Cursors.clampLimit(limit);
		StringBuilder where = new StringBuilder("i.school_id = :s");
		if (studentId != null) {
			where.append(" and i.student_id = :student");
		}
		if (status != null) {
			where.append(" and i.status = :status");
		}
		if (runId != null) {
			where.append(" and i.run_id = :run");
		}
		if (dueFrom != null) {
			where.append(" and i.due_date >= :from");
		}
		if (dueTo != null) {
			where.append(" and i.due_date <= :to");
		}
		UUID after = FeePaging.after(cursor);
		if (after != null) {
			where.append(" and i.id < :after");
		}
		JdbcClient.StatementSpec spec = this.jdbc.sql(SELECT + " where " + where + " order by i.id desc limit :limit")
			.param("s", schoolId)
			.param("limit", size + 1);
		if (studentId != null) {
			spec = spec.param("student", studentId);
		}
		if (status != null) {
			spec = spec.param("status", status.name());
		}
		if (runId != null) {
			spec = spec.param("run", runId);
		}
		if (dueFrom != null) {
			spec = spec.param("from", dueFrom);
		}
		if (dueTo != null) {
			spec = spec.param("to", dueTo);
		}
		if (after != null) {
			spec = spec.param("after", after);
		}
		return FeePaging.page(spec.query(FeeInvoiceService::summary).list(), size, InvoiceSummary::id);
	}

	@Transactional(readOnly = true)
	public InvoiceView get(CurrentUser user, UUID schoolId, UUID invoiceId) {
		this.access.requireRead(user, schoolId);
		return view(schoolId, invoiceId);
	}

	/** Every invoice of one student of the school (newest first) and the totals of the open ones. */
	@Transactional(readOnly = true)
	public StatementView statement(CurrentUser user, UUID schoolId, UUID studentId) {
		this.access.requireRead(user, schoolId);
		this.access.requireSchoolStudent(schoolId, studentId);
		List<InvoiceSummary> invoices = this.jdbc.sql(SELECT + " where i.school_id = :s and i.student_id = :student and i.status <> 'DRAFT' order by i.id desc")
			.param("s", schoolId)
			.param("student", studentId)
			.query(FeeInvoiceService::summary)
			.list();
		long total = 0;
		long paid = 0;
		long overdue = 0;
		for (InvoiceSummary i : invoices) {
			if (InvoiceRows.OPEN.contains(i.status())) {
				total += i.totalMinor();
				paid += i.paidMinor();
				if (i.status() == InvoiceStatus.OVERDUE) {
					overdue += i.balanceMinor();
				}
			}
		}
		String name = this.jdbc.sql("select display_name from users where id = :id").param("id", studentId).query(String.class).single();
		String currency = invoices.isEmpty() ? null : invoices.getFirst().currencyCode();
		return new StatementView(studentId, name, currency, new StatementTotals(total, paid, Math.max(0, total - paid), overdue), invoices);
	}

	/** Cancels an ISSUED or OVERDUE invoice that nothing was paid on; its billing period stays used (a rerun will not bill it again). */
	public InvoiceView cancel(CurrentUser user, UUID schoolId, UUID invoiceId, CancelInvoiceRequest r) {
		this.access.requireManage(user, schoolId);
		String status = this.jdbc.sql("select status || '|' || amount_paid_minor from invoices where id = :id and school_id = :s for update")
			.param("id", invoiceId)
			.param("s", schoolId)
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.invoice_not_found"));
		String[] parts = status.split("\\|");
		if (!(parts[0].equals("ISSUED") || parts[0].equals("OVERDUE")) || !parts[1].equals("0")) {
			throw ApiException.conflict("fee.invoice_not_cancellable");
		}
		this.jdbc.sql("""
				update invoices set status = 'CANCELLED', cancelled_at = now(), cancelled_by = :by, cancel_reason_code = :reason,
				       updated_at = now(), version = version + 1
				where id = :id""")
			.param("by", user.userId())
			.param("reason", r.reasonCode().name())
			.param("id", invoiceId)
			.update();
		this.audit.record(AuditEntry.of("fees.invoice.cancel", AuditOutcome.SUCCESS)
			.target("invoice", invoiceId)
			.school(schoolId)
			.metadata("reasonCode", r.reasonCode().name()));
		return view(schoolId, invoiceId);
	}

	private InvoiceView view(UUID schoolId, UUID invoiceId) {
		Row r = this.jdbc.sql(SELECT + " where i.id = :id and i.school_id = :s and i.status <> 'DRAFT'")
			.param("id", invoiceId)
			.param("s", schoolId)
			.query(FeeInvoiceService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.invoice_not_found"));
		InvoiceSummary s = r.summary();
		return new InvoiceView(s.id(), s.number(), s.studentId(), s.studentName(), s.currencyCode(), s.issueDate(), s.dueDate(),
				r.subtotal(), r.discount(), s.totalMinor(), s.paidMinor(), s.balanceMinor(), s.status(), r.runId(),
				this.rows.lines(invoiceId), this.rows.installments(invoiceId),
				this.credits.openAfterPending(invoiceId));
	}

	private record Row(InvoiceSummary summary, long subtotal, long discount, UUID runId) {
	}

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(summary(rs, i), rs.getLong("subtotal_minor"), rs.getLong("discount_minor"), Rows.uuid(rs, "run_id"));
	}

	private static InvoiceSummary summary(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		InvoiceStatus status = InvoiceStatus.valueOf(rs.getString("status"));
		long total = rs.getLong("total_minor");
		long paid = rs.getLong("amount_paid_minor");
		return new InvoiceSummary(Rows.uuid(rs, "id"), rs.getString("invoice_number"), Rows.uuid(rs, "student_id"),
				rs.getString("display_name"), rs.getString("currency_code").trim(), Rows.date(rs, "issue_date"),
				Rows.date(rs, "due_date"), total, paid, InvoiceRows.balance(status, total, paid), status);
	}

}
