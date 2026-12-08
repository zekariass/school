package com.nemaz.school.fees.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.application.FeeLedger.Allocation;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Where a student's credit is spent (owner decision D47), next to {@link FeeLedger} and through it. In the caller's transaction:
 * <ul>
 * <li><b>apply</b>: a credit pays one open invoice of the same student, school and currency: allocations (append-only rows of
 * {@code payment_allocations} that name the credit application), one negative APPLIED row of {@code student_fee_credits} that names
 * it too, and the invoice settled from its totals;</li>
 * <li><b>return</b>: money of the credit given back to the family outside the system: one negative RETURNED row;</li>
 * <li>the <b>reversal</b> of either (a void): a negative allocation for each allocation and a REVERSAL of the credit row, each
 * once.</li>
 * </ul>
 * Locks, always in this order: the invoice (id order, {@link FeeLedger#lockInvoices}), then the credit account
 * ({@link FeeLedger#lockCredit}), then the balance and what is open are read and the amount is refused (409) when it is more than
 * either. Two uses of one credit, a use and a payment of the same invoice, and a use and a return are therefore serialized and can
 * never spend more than there is; the database guard of {@code student_fee_credits} refuses a balance below zero as a second wall.
 */
@Component
class CreditLedger {

	private static final Set<String> PAYABLE = Set.of("ISSUED", "PARTIALLY_PAID", "OVERDUE");

	private final FeeLedger ledger;

	private final JdbcClient jdbc;

	private final Clock clock;

	CreditLedger(FeeLedger ledger, JdbcClient jdbc, Clock clock) {
		this.ledger = ledger;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** What one approved credit application must do. */
	record Use(UUID applicationId, UUID schoolId, UUID studentId, UUID invoiceId, long amountMinor, String currencyCode, UUID actorId) {
	}

	/**
	 * Pays the invoice from the credit. 409 {@code fee.invoice_not_payable} for an invoice that no longer asks for money (cancelled),
	 * {@code fee.nothing_due} for one that is paid, {@code fee.credit_more_than_open} when the amount is above what is open now and
	 * {@code fee.credit_insufficient} when it is above the credit now; nothing is written then.
	 */
	void apply(Use use) {
		this.ledger.lockInvoices(List.of(use.invoiceId()));
		String status = this.jdbc.sql("select status from invoices where id = :id and school_id = :s and student_id = :st and currency_code = :c")
			.param("id", use.invoiceId())
			.param("s", use.schoolId())
			.param("st", use.studentId())
			.param("c", use.currencyCode())
			.query(String.class)
			.optional()
			.orElseThrow(() -> ApiException.conflict("fee.invoice_not_payable"));
		if ("PAID".equals(status)) {
			throw ApiException.conflict("fee.nothing_due");
		}
		if (!PAYABLE.contains(status)) {
			throw ApiException.conflict("fee.invoice_not_payable");
		}
		if (use.amountMinor() > this.ledger.openOn(use.invoiceId())) {
			throw ApiException.conflict("fee.credit_more_than_open");
		}
		this.ledger.lockCredit(use.schoolId(), use.studentId(), use.currencyCode());
		if (use.amountMinor() > this.ledger.creditBalance(use.schoolId(), use.studentId(), use.currencyCode())) {
			throw ApiException.conflict("fee.credit_insufficient");
		}
		List<Allocation> plan = this.ledger.plan(use.schoolId(), use.studentId(), use.currencyCode(), List.of(use.invoiceId()), null,
				use.amountMinor());
		if (plan.stream().mapToLong(Allocation::amount).sum() != use.amountMinor()) {
			// the instalments ask for less than the invoice's total: never allocate part and keep the rest unaccounted
			throw ApiException.conflict("fee.credit_more_than_open");
		}
		Instant now = this.clock.instant();
		this.ledger.insertAllocations(plan, use.schoolId(), null, null, use.applicationId(), use.actorId(), now);
		this.jdbc.sql("""
				insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_application_id,
				                                 created_at, created_by)
				values (:id, :s, :st, :c, :amount, 'APPLIED', :ca, :at, :by)""")
			.param("id", Ids.newId())
			.param("s", use.schoolId())
			.param("st", use.studentId())
			.param("c", use.currencyCode())
			.param("amount", -use.amountMinor())
			.param("ca", use.applicationId())
			.param("at", java.sql.Timestamp.from(now))
			.param("by", use.actorId())
			.update();
		this.ledger.settleFromTotals(use.invoiceId());
	}

	/**
	 * Reverses an applied credit: a negative row for each of its allocations and a REVERSAL of its APPLIED credit row (each once),
	 * then the invoices settled again from their totals. The credit is whole again.
	 */
	void reverseApplication(UUID applicationId, UUID actorId) {
		record Row(UUID id, UUID schoolId, UUID invoiceId, UUID installmentId, long amount) {
		}
		List<Row> rows = this.jdbc.sql("""
				select a.id, a.school_id, a.invoice_id, a.installment_id, a.amount_minor from payment_allocations a
				where a.credit_application_id = :ca and a.amount_minor > 0
				  and not exists (select 1 from payment_allocations r where r.reverses_id = a.id)
				order by a.id""")
			.param("ca", applicationId)
			.query((rs, i) -> new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "invoice_id"),
					Rows.uuid(rs, "installment_id"), rs.getLong("amount_minor")))
			.list();
		Set<UUID> invoices = new TreeSet<>();
		rows.forEach((r) -> invoices.add(r.invoiceId()));
		this.ledger.lockInvoices(invoices);
		Instant now = this.clock.instant();
		for (Row r : rows) {
			this.jdbc.sql("""
					insert into payment_allocations (id, school_id, credit_application_id, invoice_id, installment_id, amount_minor,
					                                 reverses_id, allocated_at, allocated_by)
					values (:id, :s, :ca, :inv, :inst, :amount, :rev, :at, :by)""")
				.param("id", Ids.newId())
				.param("s", r.schoolId())
				.param("ca", applicationId)
				.param("inv", r.invoiceId())
				.param("inst", r.installmentId())
				.param("amount", -r.amount())
				.param("rev", r.id())
				.param("at", java.sql.Timestamp.from(now))
				.param("by", actorId)
				.update();
		}
		reverseCreditRow(REVERSE_APPLIED, applicationId, actorId, now);
		invoices.forEach(this.ledger::settleFromTotals);
	}

	/** Reduces the credit by a verified return. 409 {@code fee.credit_insufficient} when the credit no longer holds the amount. */
	void returnCredit(UUID returnId, UUID schoolId, UUID studentId, long amountMinor, String currencyCode, UUID actorId) {
		this.ledger.lockCredit(schoolId, studentId, currencyCode);
		if (amountMinor > this.ledger.creditBalance(schoolId, studentId, currencyCode)) {
			throw ApiException.conflict("fee.credit_insufficient");
		}
		this.jdbc.sql("""
				insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_return_id, created_at,
				                                 created_by)
				values (:id, :s, :st, :c, :amount, 'RETURNED', :cr, :at, :by)""")
			.param("id", Ids.newId())
			.param("s", schoolId)
			.param("st", studentId)
			.param("c", currencyCode)
			.param("amount", -amountMinor)
			.param("cr", returnId)
			.param("at", java.sql.Timestamp.from(this.clock.instant()))
			.param("by", actorId)
			.update();
	}

	/** Restores the credit of a voided return: a REVERSAL of its RETURNED row (once). */
	void reverseReturn(UUID returnId, UUID actorId) {
		reverseCreditRow(REVERSE_RETURNED, returnId, actorId, this.clock.instant());
	}

	/** What pending applications and returns of the student hold of the credit (not spent yet, but not free for a new one). */
	long pendingHeld(UUID schoolId, UUID studentId, String currencyCode) {
		return this.jdbc.sql("""
				select (select coalesce(sum(amount_minor), 0) from fee_credit_applications
				        where school_id = :s and student_id = :st and currency_code = :c and status = 'PENDING')
				     + (select coalesce(sum(amount_minor), 0) from fee_credit_returns
				        where school_id = :s and student_id = :st and currency_code = :c and status = 'PENDING')""")
			.param("s", schoolId)
			.param("st", studentId)
			.param("c", currencyCode)
			.query(Long.class)
			.single();
	}

	/** What pending manual payments and pending credit applications already hold of this invoice. */
	long pendingOnInvoice(UUID invoiceId) {
		return this.jdbc.sql("""
				select (select coalesce(sum(amount_minor), 0) from manual_payments where invoice_id = :inv and status = 'PENDING')
				     + (select coalesce(sum(amount_minor), 0) from fee_credit_applications where invoice_id = :inv and status = 'PENDING')""")
			.param("inv", invoiceId)
			.query(Long.class)
			.single();
	}

	/** The most a new use of credit may ask of the invoice: what is open less what already waits for it. */
	long openAfterPending(UUID invoiceId) {
		return Math.max(0, openOn(invoiceId) - pendingOnInvoice(invoiceId));
	}

	/** The credit's balance in a currency (see {@link FeeLedger#creditBalance}). */
	long balance(UUID schoolId, UUID studentId, String currencyCode) {
		return this.ledger.creditBalance(schoolId, studentId, currencyCode);
	}

	/** What is open on the invoice now (0 when it asks for nothing). */
	long openOn(UUID invoiceId) {
		return this.ledger.openOn(invoiceId);
	}

	private static final String REVERSE_APPLIED = """
			insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_application_id, reverses_id,
			                                 created_at, created_by)
			select :id, c.school_id, c.student_id, c.currency_code, -c.amount_minor, 'REVERSAL', c.credit_application_id, c.id, :at, :by
			from student_fee_credits c
			where c.credit_application_id = :src and c.kind = 'APPLIED'
			  and not exists (select 1 from student_fee_credits r where r.reverses_id = c.id)""";

	private static final String REVERSE_RETURNED = """
			insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, credit_return_id, reverses_id,
			                                 created_at, created_by)
			select :id, c.school_id, c.student_id, c.currency_code, -c.amount_minor, 'REVERSAL', c.credit_return_id, c.id, :at, :by
			from student_fee_credits c
			where c.credit_return_id = :src and c.kind = 'RETURNED'
			  and not exists (select 1 from student_fee_credits r where r.reverses_id = c.id)""";

	private void reverseCreditRow(String sql, UUID sourceId, UUID actorId, Instant now) {
		this.jdbc.sql(sql)
			.param("id", Ids.newId())
			.param("src", sourceId)
			.param("at", java.sql.Timestamp.from(now))
			.param("by", actorId)
			.update();
	}

}
