package com.nemaz.school.fees.application;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.application.FeeModels.InstallmentView;
import com.nemaz.school.fees.application.FeeModels.InvoiceLineView;
import com.nemaz.school.fees.application.FeeModels.InvoiceStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads the lines and instalments of an invoice and derives its balance (shared by the staff and the guardian views). */
@Component
class InvoiceRows {

	/** Statuses in which an invoice still asks for money. */
	static final Set<InvoiceStatus> OPEN = Set.of(InvoiceStatus.ISSUED, InvoiceStatus.PARTIALLY_PAID, InvoiceStatus.OVERDUE);

	private final JdbcClient jdbc;

	InvoiceRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** What is still owed: the total less what was paid for an open invoice, nothing for any other status. */
	static long balance(InvoiceStatus status, long total, long paid) {
		return OPEN.contains(status) ? Math.max(0, total - paid) : 0;
	}

	List<InvoiceLineView> lines(UUID invoiceId) {
		return this.jdbc.sql("""
				select id, fee_item_id, description, quantity, unit_amount_minor, discount_minor, total_minor from invoice_lines
				where invoice_id = :id order by id""")
			.param("id", invoiceId)
			.query((rs, i) -> new InvoiceLineView(Rows.uuid(rs, "id"), Rows.uuid(rs, "fee_item_id"), rs.getString("description"),
					rs.getInt("quantity"), rs.getLong("unit_amount_minor"), rs.getLong("discount_minor"), rs.getLong("total_minor")))
			.list();
	}

	List<InstallmentView> installments(UUID invoiceId) {
		return this.jdbc.sql("""
				select id, installment_no, due_date, amount_minor, paid_minor from invoice_installments
				where invoice_id = :id order by installment_no""")
			.param("id", invoiceId)
			.query((rs, i) -> new InstallmentView(Rows.uuid(rs, "id"), rs.getInt("installment_no"), Rows.date(rs, "due_date"),
					rs.getLong("amount_minor"), rs.getLong("paid_minor")))
			.list();
	}

}
