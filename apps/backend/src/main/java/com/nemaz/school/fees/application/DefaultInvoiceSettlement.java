package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.InvoiceSettlement;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link InvoiceSettlement}: the paid amounts of an invoice are <b>set from the allocation totals</b> the payment side computes,
 * never moved by a delta, so a repeated call changes nothing and a reversal (a smaller total) moves the invoice back. The invoice
 * row is locked while it is settled.
 */
@Component
@Transactional
class DefaultInvoiceSettlement implements InvoiceSettlement {

	private final JdbcClient jdbc;

	private final FeeAccess access;

	private final AuditLog audit;

	DefaultInvoiceSettlement(JdbcClient jdbc, FeeAccess access, AuditLog audit) {
		this.jdbc = jdbc;
		this.access = access;
		this.audit = audit;
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<InvoiceFacts> find(UUID invoiceId) {
		return facts(invoiceId, false);
	}

	@Override
	public InvoiceFacts settle(UUID invoiceId, long allocatedMinor, Map<UUID, Long> installmentAllocatedMinor) {
		InvoiceFacts invoice = facts(invoiceId, true).orElseThrow(() -> ApiException.notFound("fee.invoice_not_found"));
		if (!Set.of("ISSUED", "PARTIALLY_PAID", "PAID", "OVERDUE").contains(invoice.status())) {
			throw ApiException.conflict("fee.invoice_not_payable");
		}
		if (allocatedMinor < 0 || allocatedMinor > invoice.totalMinor()) {
			throw ApiException.conflict("fee.settlement_invalid");
		}
		Map<UUID, Long> perInstallment = new HashMap<>(installmentAllocatedMinor);
		for (InstallmentFacts i : invoice.installments()) {
			long paid = perInstallment.getOrDefault(i.installmentId(), 0L);
			if (paid < 0 || paid > i.amountMinor()) {
				throw ApiException.conflict("fee.settlement_invalid");
			}
			perInstallment.put(i.installmentId(), paid);
		}
		if (perInstallment.size() != invoice.installments().size()) {
			throw ApiException.conflict("fee.settlement_invalid");
		}
		for (InstallmentFacts i : invoice.installments()) {
			this.jdbc.sql("update invoice_installments set paid_minor = :paid where id = :id")
				.param("paid", perInstallment.get(i.installmentId()))
				.param("id", i.installmentId())
				.update();
		}
		String status;
		if (allocatedMinor >= invoice.totalMinor()) {
			status = "PAID";
		}
		else if (invoice.dueDate().isBefore(today(invoice))) {
			status = "OVERDUE";
		}
		else {
			status = (allocatedMinor > 0) ? "PARTIALLY_PAID" : "ISSUED";
		}
		this.jdbc.sql("update invoices set amount_paid_minor = :paid, status = :status, updated_at = now(), version = version + 1 where id = :id")
			.param("paid", allocatedMinor)
			.param("status", status)
			.param("id", invoiceId)
			.update();
		if (!status.equals(invoice.status()) || allocatedMinor != invoice.paidMinor()) {
			this.audit.record(AuditEntry.of("fees.invoice.settle", AuditOutcome.SUCCESS)
				.target("invoice", invoiceId)
				.school(invoice.schoolId())
				.metadata("status", status));
		}
		return facts(invoiceId, false).orElseThrow();
	}

	private LocalDate today(InvoiceFacts invoice) {
		return this.access.today(invoice.schoolId());
	}

	private Optional<InvoiceFacts> facts(UUID invoiceId, boolean lock) {
		return this.jdbc.sql("""
				select id, school_id, student_id, currency_code, total_minor, amount_paid_minor, status, due_date from invoices
				where id = :id""" + (lock ? " for update" : ""))
			.param("id", invoiceId)
			.query((rs, i) -> {
				UUID id = Rows.uuid(rs, "id");
				List<InstallmentFacts> installments = this.jdbc.sql("""
						select id, installment_no, due_date, amount_minor, paid_minor from invoice_installments
						where invoice_id = :id order by installment_no""")
					.param("id", id)
					.query((r2, n) -> new InstallmentFacts(Rows.uuid(r2, "id"), r2.getInt("installment_no"), Rows.date(r2, "due_date"),
							r2.getLong("amount_minor"), r2.getLong("paid_minor")))
					.list();
				return new InvoiceFacts(id, Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"), rs.getString("currency_code").trim(),
						rs.getLong("total_minor"), rs.getLong("amount_paid_minor"), rs.getString("status"), Rows.date(rs, "due_date"),
						installments);
			})
			.optional();
	}

}
