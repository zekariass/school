package com.nemaz.school.fees.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The fees module's data-subject hook (M21b; M31a/M31b/M31c). The module holds a school's money records about a student: the fee
 * assignment and discounts, invoices with their lines and instalments, manual payments, allocations, receipts, the student's
 * credit account and its applications and returns, and the cash sessions of cashiers. They carry ids, amounts, dates and codes
 * (never a name, a phone number or free text) and most of them are append-only or guarded by triggers: they are the school's
 * <b>financial records</b>.
 * <ul>
 * <li><b>Export</b>, the person's own money records only: for a student, their fee assignment, discounts (code, percent or amount),
 * invoices with lines and instalments, manual payments (method, amount, date, status; the cheque or slip number), receipts and
 * credit movements; for a guardian, the invoices billed to them (number, dates, amounts, lines: never the child's id) and the receipts of the
 * online payments they made. Never another student's invoice, the cashier's till or other people's payments.</li>
 * <li><b>Erasure keeps the financial record and removes the person from it.</b> Invoices, payments, allocations, receipts,
 * credit movements and cash sessions are <b>kept</b> ({@link RetainedReason#LEGAL_RECORD}: what finance and tax law need, the
 * period is counsel's, U-59): they hold ids and amounts, and the student's and payer's accounts are anonymized, so they point at
 * nobody. What is not the ledger goes: the student's discounts (a code such as {@code HARDSHIP} is family data and the
 * invoices already carry the amount), their billing exceptions, and their open fee assignment is ended; a guardian's link on the invoices
 * they were billed ({@code bill_to_guardian_id}) is cleared. Rows of a school under a legal hold are not touched
 * ({@code LEGAL_HOLD}). Idempotent.</li>
 * </ul>
 */
@Component
class FeesDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final Clock clock;

	FeesDataSubject(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "fees";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "feeAssignments", ExportRows.list(this.jdbc, """
				select id, school_id, academic_year_id, fee_structure_id, status, effective_on, ended_on from student_fee_assignments
				where student_id = :u order by effective_on, id""", "u", u));
		ExportRows.putIfAny(data, "feeDiscounts", ExportRows.list(this.jdbc, """
				select id, school_id, fee_item_id, discount_type, value_bps, amount_minor, reason_code, valid_from, valid_to, status
				from fee_discounts where student_id = :u order by created_at, id""", "u", u));
		ExportRows.putIfAny(data, "invoices", ExportRows.list(this.jdbc, """
				select id, school_id, invoice_number, currency_code, issue_date, due_date, subtotal_minor, discount_minor, total_minor,
				       amount_paid_minor, status, issued_at from invoices where student_id = :u order by issue_date, id""", "u", u));
		ExportRows.putIfAny(data, "invoiceLines", ExportRows.list(this.jdbc, """
				select l.invoice_id, l.description, l.quantity, l.unit_amount_minor, l.discount_minor, l.total_minor
				from invoice_lines l join invoices i on i.id = l.invoice_id and i.school_id = l.school_id
				where i.student_id = :u order by i.issue_date, l.invoice_id, l.id""", "u", u));
		ExportRows.putIfAny(data, "installments", ExportRows.list(this.jdbc, """
				select n.invoice_id, n.installment_no, n.due_date, n.amount_minor, n.paid_minor
				from invoice_installments n join invoices i on i.id = n.invoice_id and i.school_id = n.school_id
				where i.student_id = :u order by i.issue_date, n.invoice_id, n.installment_no""", "u", u));
		ExportRows.putIfAny(data, "manualPayments", ExportRows.list(this.jdbc, """
				select id, school_id, invoice_id, method, amount_minor, currency_code, received_on, reference, status, recorded_at
				from manual_payments where student_id = :u order by received_on, id""", "u", u));
		ExportRows.putIfAny(data, "receipts", ExportRows.list(this.jdbc, """
				select id, school_id, receipt_no, method, amount_minor, currency_code, allocated_minor, credit_minor, status, issued_at
				from receipts where student_id = :u order by issued_at, id""", "u", u));
		ExportRows.putIfAny(data, "creditAccount", ExportRows.list(this.jdbc, """
				select school_id, currency_code, kind, amount_minor, created_at from student_fee_credits
				where student_id = :u order by created_at, id""", "u", u));
		ExportRows.putIfAny(data, "creditApplications", ExportRows.list(this.jdbc, """
				select id, school_id, invoice_id, amount_minor, currency_code, status, requested_at from fee_credit_applications
				where student_id = :u order by requested_at, id""", "u", u));
		ExportRows.putIfAny(data, "creditReturns", ExportRows.list(this.jdbc, """
				select id, school_id, method, amount_minor, currency_code, returned_on, reference, status from fee_credit_returns
				where student_id = :u order by returned_on, id""", "u", u));
		ExportRows.putIfAny(data, "invoicesBilledToYou", ExportRows.list(this.jdbc, """
				select id, school_id, invoice_number, currency_code, issue_date, due_date, total_minor, amount_paid_minor, status
				from invoices where bill_to_guardian_id = :u and student_id <> :u order by issue_date, id""", "u", u));
		ExportRows.putIfAny(data, "receiptsOfYourPayments", ExportRows.list(this.jdbc, """
				select id, school_id, receipt_no, method, amount_minor, currency_code, status, issued_at from receipts
				where payer_user_id = :u and student_id <> :u order by issued_at, id""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		Timestamp now = Timestamp.from(this.clock.instant());
		java.sql.Date today = java.sql.Date.valueOf(this.clock.instant().atZone(ZoneOffset.UTC).toLocalDate());
		boolean any = this.jdbc.sql("delete from fee_discounts where student_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from invoice_run_exceptions where student_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update student_fee_assignments set status = 'ENDED', ended_on = :today, updated_at = :now, version = version + 1
				where student_id = :u and status <> 'ENDED' and not (school_id = any(:held))""")
			.param("u", u)
			.param("today", today)
			.param("now", now)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update invoices set bill_to_guardian_id = null, updated_at = :now, version = version + 1
				where bill_to_guardian_id = :u and not (school_id = any(:held))""")
			.param("u", u)
			.param("now", now)
			.param("held", held)
			.update() > 0;
		if (this.jdbc.sql("""
				select exists (select 1 from invoices where student_id = :u)
				    or exists (select 1 from manual_payments where student_id = :u or recorded_by = :u)
				    or exists (select 1 from receipts where student_id = :u or payer_user_id = :u or issued_by = :u)
				    or exists (select 1 from student_fee_credits where student_id = :u or created_by = :u)
				    or exists (select 1 from fee_credit_applications where student_id = :u or requested_by = :u)
				    or exists (select 1 from fee_credit_returns where student_id = :u or recorded_by = :u)
				    or exists (select 1 from payment_allocations where allocated_by = :u)
				    or exists (select 1 from cash_sessions where cashier_id = :u)
				    or exists (select 1 from cash_session_counts where counted_by = :u or decided_by = :u)""")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from fee_discounts where student_id = :u and school_id = any(:held))
				    or exists (select 1 from student_fee_assignments where student_id = :u and school_id = any(:held) and status <> 'ENDED')
				    or exists (select 1 from invoices where bill_to_guardian_id = :u and school_id = any(:held))""")
			.param("u", u)
			.param("held", held)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (!any && !kept.isEmpty()) {
			return ErasureResult.retained(kept);
		}
		return ErasureResult.of(any, kept);
	}

}
