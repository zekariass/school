package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.fees.InvoiceIssued;
import com.nemaz.school.fees.application.DiscountMath.Discount;
import com.nemaz.school.fees.application.FeeModels.BillingCycle;
import com.nemaz.school.fees.application.FeeModels.InstallmentShare;
import com.nemaz.school.fees.application.Installments.Planned;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Builds and writes one invoice for one student of a run. Everything it needs is passed in (the run's context, the student's
 * optional items, discounts and plan), so a chunk of students costs a few queries, not a few per student. Runs inside the chunk's
 * transaction. Idempotent: an invoice with the same {@code (school, student, billing_key)} is never written twice.
 */
@Component
class InvoiceWriter {

	/** One item of the structure that the run bills (its cycle matches the run's). */
	record ItemRow(UUID structureItemId, UUID feeItemId, String name, long amountMinor, boolean optional) {
	}

	/** What a run needs to know about itself. */
	record Ctx(UUID runId, UUID schoolId, UUID structureId, UUID yearId, UUID gradeLevelId, UUID campusId, String currency,
			BillingCycle cycle, String billingKey, LocalDate issueDate, int dueAfterDays, List<ItemRow> items) {
	}

	/** An ACTIVE assignment to bill. */
	record Assignment(UUID id, UUID studentId, UUID planId) {
	}

	/** The lines and totals of an invoice before it is written. */
	record Draft(List<ItemRow> items, List<Long> discounts, long subtotal, long discount, long total) {
	}

	private final JdbcClient jdbc;

	private final ApplicationEventPublisher events;

	InvoiceWriter(JdbcClient jdbc, ApplicationEventPublisher events) {
		this.jdbc = jdbc;
		this.events = events;
	}

	/** The invoice a student would get, or null when there is nothing to bill (no applicable item, or a total of zero). */
	Draft draft(Ctx ctx, Set<UUID> optionalItems, List<Discount> discounts) {
		List<ItemRow> items = ctx.items().stream().filter((i) -> !i.optional() || optionalItems.contains(i.structureItemId())).toList();
		if (items.isEmpty()) {
			return null;
		}
		List<DiscountMath.Line> lines = items.stream().map((i) -> new DiscountMath.Line(i.feeItemId(), i.amountMinor())).toList();
		List<Long> given = DiscountMath.apply(lines, discounts);
		long subtotal = items.stream().mapToLong(ItemRow::amountMinor).sum();
		long discount = given.stream().mapToLong(Long::longValue).sum();
		long total = subtotal - discount;
		return (total > 0) ? new Draft(items, given, subtotal, discount, total) : null;
	}

	/** Writes the invoice (ISSUED), its lines and instalments and publishes {@link InvoiceIssued}; false when it already existed. */
	boolean write(Ctx ctx, Assignment assignment, Draft draft, List<InstallmentShare> shares) {
		List<Planned> planned = (shares == null || shares.isEmpty()) ? List.of()
				: Installments.split(draft.total(), shares, ctx.issueDate());
		LocalDate due = planned.isEmpty() ? ctx.issueDate().plusDays(ctx.dueAfterDays()) : planned.getLast().dueDate();
		UUID invoiceId = Ids.newId();
		String number = nextNumber(ctx.schoolId(), ctx.issueDate().getYear());
		UUID written = this.jdbc.sql("""
				insert into invoices (id, school_id, invoice_number, student_id, currency_code, issue_date, due_date, subtotal_minor,
				                      discount_minor, total_minor, status, billing_key, run_id, fee_structure_id, issued_at)
				values (:id, :s, :number, :student, :currency, :issue, :due, :subtotal, :discount, :total, 'ISSUED', :key, :run,
				        :structure, now())
				on conflict (school_id, student_id, billing_key) where billing_key is not null do nothing
				returning id""")
			.param("id", invoiceId)
			.param("s", ctx.schoolId())
			.param("number", number)
			.param("student", assignment.studentId())
			.param("currency", ctx.currency())
			.param("issue", ctx.issueDate())
			.param("due", due)
			.param("subtotal", draft.subtotal())
			.param("discount", draft.discount())
			.param("total", draft.total())
			.param("key", ctx.billingKey())
			.param("run", ctx.runId())
			.param("structure", ctx.structureId())
			.query(UUID.class)
			.optional()
			.orElse(null);
		if (written == null) {
			return false;
		}
		List<ItemRow> items = draft.items();
		for (int i = 0; i < items.size(); i++) {
			ItemRow item = items.get(i);
			this.jdbc.sql("""
					insert into invoice_lines (id, invoice_id, school_id, fee_item_id, description, quantity, unit_amount_minor,
					                           discount_minor, total_minor)
					values (:id, :invoice, :s, :item, :description, 1, :unit, :discount, :total)""")
				.param("id", Ids.newId())
				.param("invoice", invoiceId)
				.param("s", ctx.schoolId())
				.param("item", item.feeItemId())
				.param("description", item.name())
				.param("unit", item.amountMinor())
				.param("discount", draft.discounts().get(i))
				.param("total", item.amountMinor() - draft.discounts().get(i))
				.update();
		}
		for (Planned p : planned) {
			this.jdbc.sql("""
					insert into invoice_installments (id, invoice_id, school_id, installment_no, due_date, amount_minor)
					values (:id, :invoice, :s, :no, :due, :amount)""")
				.param("id", Ids.newId())
				.param("invoice", invoiceId)
				.param("s", ctx.schoolId())
				.param("no", p.number())
				.param("due", p.dueDate())
				.param("amount", p.amountMinor())
				.update();
		}
		this.events.publishEvent(new InvoiceIssued(invoiceId, ctx.schoolId(), assignment.studentId(), ctx.runId()));
		return true;
	}

	/** The next number of the school's year: a locked counter row, so two runs never hand out the same number. */
	private String nextNumber(UUID schoolId, int year) {
		long next = this.jdbc.sql("""
				insert into invoice_sequences (school_id, invoice_year, last_no) values (:s, :y, 1)
				on conflict (school_id, invoice_year) do update set last_no = invoice_sequences.last_no + 1
				returning last_no""")
			.param("s", schoolId)
			.param("y", year)
			.query(Long.class)
			.single();
		return "INV-%d-%06d".formatted(year, next);
	}

}
