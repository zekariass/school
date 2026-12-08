package com.nemaz.school.fees.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.InvoiceSettlement;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLine;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLineType;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.fees.application.ReceiptWriter.Issued;
import com.nemaz.school.fees.application.ReceiptWriter.ReceiptInput;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Where money meets invoices (M31b). One confirmed payment (an in-app payment or a verified manual payment) becomes, in the
 * caller's transaction:
 * <ol>
 * <li><b>allocations</b> (append-only rows of {@code payment_allocations}) to the student's invoices in the order given, each
 * invoice up to what is still open on it, and inside an invoice to its instalments, the named one first and then the oldest; an
 * invoice that no longer asks for money (paid, cancelled) takes nothing;</li>
 * <li>a <b>credit</b> on the student's account ({@code student_fee_credits}) for whatever is left: an overpayment, or a late second
 * success for an invoice another payment already settled. Money is never lost and never allocated twice;</li>
 * <li>the invoices' paid amounts <b>set from the allocation totals</b> through {@link InvoiceSettlement#settle} (never by a
 * delta);</li>
 * <li>one <b>receipt</b> ({@link ReceiptWriter}), numbered without gaps.</li>
 * </ol>
 * A reversal (the void of a manual payment) writes a negative row for each of its allocations and its credit, then settles the
 * invoices again from the totals; it is refused while the payment's credit was used or returned since ({@code fee.credit_in_use}).
 * Lock order on every money path: invoices in id order, then the student's credit account ({@link #lockCredit}), then the receipt
 * counter, so two payments of one family never deadlock. Using and returning a credit (D47) is {@link CreditLedger}, built on the
 * allocation plan, the allocation rows and the settlement of this class.
 */
@Component
class FeeLedger {

	private static final Set<String> PAYABLE = Set.of("ISSUED", "PARTIALLY_PAID", "OVERDUE");

	private final JdbcClient jdbc;

	private final InvoiceSettlement settlement;

	private final ReceiptWriter receipts;

	private final Clock clock;

	FeeLedger(JdbcClient jdbc, InvoiceSettlement settlement, ReceiptWriter receipts, Clock clock) {
		this.jdbc = jdbc;
		this.settlement = settlement;
		this.receipts = receipts;
		this.clock = clock;
	}

	/** Confirmed money for one student. Exactly one of {@code paymentId} and {@code manualPaymentId} is set. */
	record Money(UUID schoolId, UUID studentId, UUID paymentId, UUID manualPaymentId, UUID payerUserId, ReceiptMethod method,
			long amountMinor, String currencyCode, UUID actorId) {
	}

	/** What a payment became. */
	record Applied(UUID receiptId, String receiptNumber, long allocatedMinor, long creditMinor, Set<UUID> invoiceIds) {
	}

	private record Invoice(UUID id, String number, UUID schoolId, UUID studentId, String currency, long total, String status) {
	}

	private record Installment(UUID id, int number, long amount) {
	}

	record Allocation(UUID invoiceId, String invoiceNumber, UUID installmentId, Integer installmentNo, long amount) {
	}

	/**
	 * Locks the invoices (in id order) and answers them by id. Call it before deciding anything about them, so that parallel
	 * payments of the same invoices are serialized.
	 */
	void lockInvoices(java.util.Collection<UUID> invoiceIds) {
		for (UUID id : new TreeSet<>(invoiceIds)) {
			this.jdbc.sql("select id from invoices where id = :id for update").param("id", id).query(UUID.class).optional();
		}
	}

	/**
	 * The open invoices of a student at a school in a currency, oldest due first (then oldest issued): the order in which a
	 * payment that names no invoice is allocated.
	 */
	List<UUID> openInvoices(UUID schoolId, UUID studentId, String currencyCode) {
		return this.jdbc.sql("""
				select id from invoices
				where school_id = :s and student_id = :st and currency_code = :c and status in ('ISSUED', 'PARTIALLY_PAID', 'OVERDUE')
				order by due_date, issue_date, id""")
			.param("s", schoolId)
			.param("st", studentId)
			.param("c", currencyCode)
			.query(UUID.class)
			.list();
	}

	/** What is still open on an invoice: its total less the sum of its allocations; 0 for an invoice that asks for nothing. */
	long openOn(UUID invoiceId) {
		Invoice invoice = invoice(invoiceId);
		if (invoice == null || !PAYABLE.contains(invoice.status())) {
			return 0;
		}
		return Math.max(0, invoice.total() - allocated(invoiceId));
	}

	/** What is still open on one instalment (its amount less its allocations); 0 when its invoice asks for nothing. */
	long openOnInstallment(UUID invoiceId, UUID installmentId) {
		Invoice invoice = invoice(invoiceId);
		if (invoice == null || !PAYABLE.contains(invoice.status())) {
			return 0;
		}
		long amount = this.jdbc.sql("select amount_minor from invoice_installments where id = :id and invoice_id = :inv")
			.param("id", installmentId)
			.param("inv", invoiceId)
			.query(Long.class)
			.optional()
			.orElse(0L);
		long paid = this.jdbc.sql("select coalesce(sum(amount_minor), 0) from payment_allocations where installment_id = :id")
			.param("id", installmentId)
			.query(Long.class)
			.single();
		return Math.max(0, Math.min(amount - paid, invoice.total() - allocated(invoiceId)));
	}

	/**
	 * Allocates the money to {@code invoiceOrder} (the caller has locked them), keeps the rest as a credit, settles the invoices
	 * from their totals and issues the receipt. {@code firstInstallment} is the instalment a payment was made for (null: oldest
	 * first).
	 */
	Applied apply(Money money, List<UUID> invoiceOrder, UUID firstInstallment) {
		lockInvoices(invoiceOrder);
		Instant now = this.clock.instant();
		List<Allocation> allocations = plan(money.schoolId(), money.studentId(), money.currencyCode(), invoiceOrder, firstInstallment,
				money.amountMinor());
		insertAllocations(allocations, money.schoolId(), money.paymentId(), money.manualPaymentId(), null, money.actorId(), now);
		long remaining = money.amountMinor() - allocations.stream().mapToLong(Allocation::amount).sum();
		long credit = remaining;
		if (credit > 0) {
			this.jdbc.sql("""
					insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, payment_id,
					                                 manual_payment_id, created_at, created_by)
					values (:id, :s, :st, :c, :amount, 'OVERPAYMENT', :p, :m, :at, :by)""")
				.param("id", Ids.newId())
				.param("s", money.schoolId())
				.param("st", money.studentId())
				.param("c", money.currencyCode())
				.param("amount", credit)
				.param("p", money.paymentId())
				.param("m", money.manualPaymentId())
				.param("at", java.sql.Timestamp.from(now))
				.param("by", money.actorId())
				.update();
		}
		Map<UUID, Boolean> touched = new LinkedHashMap<>();
		allocations.forEach((a) -> touched.put(a.invoiceId(), true));
		touched.keySet().forEach(this::settleFromTotals);
		List<ReceiptLine> lines = new ArrayList<>();
		for (Allocation a : allocations) {
			lines.add(new ReceiptLine(ReceiptLineType.INVOICE, a.invoiceId(), a.invoiceNumber(), a.installmentNo(), a.amount()));
		}
		if (credit > 0) {
			lines.add(new ReceiptLine(ReceiptLineType.CREDIT, null, null, null, credit));
		}
		Issued receipt = this.receipts.issue(new ReceiptInput(money.schoolId(), money.studentId(), money.paymentId(),
				money.manualPaymentId(), money.payerUserId(), money.method(), money.amountMinor(), money.currencyCode(), lines,
				money.actorId()));
		return new Applied(receipt.id(), receipt.number(), money.amountMinor() - credit, credit, touched.keySet());
	}

	/**
	 * How {@code amount} is allocated to {@code invoiceOrder} (the caller has locked them): each invoice up to what is still open on
	 * it, inside an invoice to {@code firstInstallment} first and then the oldest instalment. Invoices of another school, student
	 * or currency, and invoices that no longer ask for money, take nothing. Writes nothing.
	 */
	List<Allocation> plan(UUID schoolId, UUID studentId, String currencyCode, List<UUID> invoiceOrder, UUID firstInstallment,
			long amount) {
		long remaining = amount;
		List<Allocation> allocations = new ArrayList<>();
		for (UUID invoiceId : invoiceOrder) {
			if (remaining <= 0) {
				break;
			}
			Invoice invoice = invoice(invoiceId);
			if (invoice == null || !PAYABLE.contains(invoice.status()) || !invoice.schoolId().equals(schoolId)
					|| !invoice.studentId().equals(studentId) || !invoice.currency().equals(currencyCode)) {
				continue;
			}
			long open = Math.max(0, invoice.total() - allocated(invoiceId));
			long take = Math.min(remaining, open);
			if (take <= 0) {
				continue;
			}
			List<Installment> installments = installments(invoiceId);
			if (installments.isEmpty()) {
				allocations.add(new Allocation(invoiceId, invoice.number(), null, null, take));
				remaining -= take;
				continue;
			}
			Map<UUID, Long> paidPer = installmentAllocations(invoiceId);
			List<Installment> order = new ArrayList<>(installments);
			order.sort(Comparator.comparing((Installment i) -> !i.id().equals(firstInstallment)).thenComparingInt(Installment::number));
			for (Installment installment : order) {
				if (take <= 0) {
					break;
				}
				long instOpen = Math.max(0, installment.amount() - paidPer.getOrDefault(installment.id(), 0L));
				long part = Math.min(take, instOpen);
				if (part > 0) {
					allocations.add(new Allocation(invoiceId, invoice.number(), installment.id(), installment.number(), part));
					take -= part;
					remaining -= part;
				}
			}
		}
		return allocations;
	}

	/** Writes the allocations (append-only rows) of one source: exactly one of the three source ids is set. */
	void insertAllocations(List<Allocation> allocations, UUID schoolId, UUID paymentId, UUID manualPaymentId, UUID creditApplicationId,
			UUID actorId, Instant now) {
		for (Allocation a : allocations) {
			this.jdbc.sql("""
					insert into payment_allocations (id, school_id, payment_id, manual_payment_id, credit_application_id, invoice_id,
					                                 installment_id, amount_minor, allocated_at, allocated_by)
					values (:id, :s, :p, :m, :ca, :inv, :inst, :amount, :at, :by)""")
				.param("id", Ids.newId())
				.param("s", schoolId)
				.param("p", paymentId)
				.param("m", manualPaymentId)
				.param("ca", creditApplicationId)
				.param("inv", a.invoiceId())
				.param("inst", a.installmentId())
				.param("amount", a.amount())
				.param("at", java.sql.Timestamp.from(now))
				.param("by", actorId)
				.update();
		}
	}

	/**
	 * Reverses everything a manual payment did: a negative row for each of its allocations and for its credit (each once), then the
	 * invoices settled again from their totals. Answers the invoices it touched.
	 */
	Set<UUID> reverseManual(UUID manualPaymentId, UUID actorId) {
		record Row(UUID id, UUID schoolId, UUID invoiceId, UUID installmentId, long amount) {
		}
		List<Row> rows = this.jdbc.sql("""
				select a.id, a.school_id, a.invoice_id, a.installment_id, a.amount_minor from payment_allocations a
				where a.manual_payment_id = :m and a.amount_minor > 0
				  and not exists (select 1 from payment_allocations r where r.reverses_id = a.id)
				order by a.id""")
			.param("m", manualPaymentId)
			.query((rs, i) -> new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "invoice_id"),
					Rows.uuid(rs, "installment_id"), rs.getLong("amount_minor")))
			.list();
		Set<UUID> invoices = new TreeSet<>();
		rows.forEach((r) -> invoices.add(r.invoiceId()));
		lockInvoices(invoices);
		requireCreditUnspent(manualPaymentId);
		Instant now = this.clock.instant();
		for (Row r : rows) {
			this.jdbc.sql("""
					insert into payment_allocations (id, school_id, manual_payment_id, invoice_id, installment_id, amount_minor,
					                                 reverses_id, allocated_at, allocated_by)
					values (:id, :s, :m, :inv, :inst, :amount, :rev, :at, :by)""")
				.param("id", Ids.newId())
				.param("s", r.schoolId())
				.param("m", manualPaymentId)
				.param("inv", r.invoiceId())
				.param("inst", r.installmentId())
				.param("amount", -r.amount())
				.param("rev", r.id())
				.param("at", java.sql.Timestamp.from(now))
				.param("by", actorId)
				.update();
		}
		this.jdbc.sql("""
				insert into student_fee_credits (id, school_id, student_id, currency_code, amount_minor, kind, manual_payment_id, reverses_id,
				                                 created_at, created_by)
				select :id, c.school_id, c.student_id, c.currency_code, -c.amount_minor, 'REVERSAL', c.manual_payment_id, c.id, :at, :by
				from student_fee_credits c
				where c.manual_payment_id = :m and c.kind = 'OVERPAYMENT'
				  and not exists (select 1 from student_fee_credits r where r.reverses_id = c.id)""")
			.param("id", Ids.newId())
			.param("m", manualPaymentId)
			.param("at", java.sql.Timestamp.from(now))
			.param("by", actorId)
			.update();
		invoices.forEach(this::settleFromTotals);
		return invoices;
	}

	/**
	 * A manual payment's credit can be taken back only while the student's credit still holds it: when part of the credit was
	 * applied to another invoice or returned to the family since, the void is refused (409 {@code fee.credit_in_use}) until that
	 * use or return is voided first. Takes the credit account's lock (after the invoices' locks), so a parallel use cannot slip in
	 * between the check and the reversal; the database guard refuses a balance below zero as well.
	 */
	private void requireCreditUnspent(UUID manualPaymentId) {
		record Credit(UUID schoolId, UUID studentId, String currency, long amount) {
		}
		Credit credit = this.jdbc.sql("""
				select c.school_id, c.student_id, c.currency_code, c.amount_minor from student_fee_credits c
				where c.manual_payment_id = :m and c.kind = 'OVERPAYMENT'
				  and not exists (select 1 from student_fee_credits r where r.reverses_id = c.id)""")
			.param("m", manualPaymentId)
			.query((rs, i) -> new Credit(Rows.uuid(rs, "school_id"), Rows.uuid(rs, "student_id"), rs.getString("currency_code").trim(),
					rs.getLong("amount_minor")))
			.optional()
			.orElse(null);
		if (credit == null) {
			return;
		}
		lockCredit(credit.schoolId(), credit.studentId(), credit.currency());
		if (creditBalance(credit.schoolId(), credit.studentId(), credit.currency()) < credit.amount()) {
			throw ApiException.conflict("fee.credit_in_use");
		}
	}

	/**
	 * Locks one credit account (school, student, currency) until the transaction ends, with the same key the database guard of
	 * {@code student_fee_credits} uses. Lock order on every path: invoices (id order), then this, then the receipt counter.
	 */
	void lockCredit(UUID schoolId, UUID studentId, String currencyCode) {
		this.jdbc.sql("select 1 from (select fee_credit_lock(:s, :st, :c)) as locked")
			.param("s", schoolId)
			.param("st", studentId)
			.param("c", currencyCode)
			.query(Integer.class)
			.single();
	}

	/** The credit a student holds at a school in a currency: the sum of the ledger (read after {@link #lockCredit} to spend it). */
	long creditBalance(UUID schoolId, UUID studentId, String currencyCode) {
		return this.jdbc.sql("""
				select coalesce(sum(amount_minor), 0) from student_fee_credits
				where school_id = :s and student_id = :st and currency_code = :c""")
			.param("s", schoolId)
			.param("st", studentId)
			.param("c", currencyCode)
			.query(Long.class)
			.single();
	}

	/** Sets the invoice's paid amounts from the sums of its allocations (never a delta). */
	void settleFromTotals(UUID invoiceId) {
		long total = allocated(invoiceId);
		Map<UUID, Long> perInstallment = new HashMap<>(installmentAllocations(invoiceId));
		for (Installment i : installments(invoiceId)) {
			perInstallment.putIfAbsent(i.id(), 0L);
		}
		this.settlement.settle(invoiceId, total, perInstallment);
	}

	private long allocated(UUID invoiceId) {
		return this.jdbc.sql("select coalesce(sum(amount_minor), 0) from payment_allocations where invoice_id = :id")
			.param("id", invoiceId)
			.query(Long.class)
			.single();
	}

	private Map<UUID, Long> installmentAllocations(UUID invoiceId) {
		Map<UUID, Long> sums = new HashMap<>();
		this.jdbc.sql("""
				select installment_id, coalesce(sum(amount_minor), 0) as total from payment_allocations
				where invoice_id = :id and installment_id is not null group by installment_id""")
			.param("id", invoiceId)
			.query((rs, i) -> sums.put(Rows.uuid(rs, "installment_id"), rs.getLong("total")))
			.list();
		return sums;
	}

	private Invoice invoice(UUID invoiceId) {
		return this.jdbc.sql("select id, invoice_number, school_id, student_id, currency_code, total_minor, status from invoices where id = :id")
			.param("id", invoiceId)
			.query((rs, i) -> new Invoice(Rows.uuid(rs, "id"), rs.getString("invoice_number"), Rows.uuid(rs, "school_id"),
					Rows.uuid(rs, "student_id"), rs.getString("currency_code").trim(), rs.getLong("total_minor"), rs.getString("status")))
			.optional()
			.orElse(null);
	}

	private List<Installment> installments(UUID invoiceId) {
		return this.jdbc.sql("select id, installment_no, amount_minor from invoice_installments where invoice_id = :id order by installment_no")
			.param("id", invoiceId)
			.query((rs, i) -> new Installment(Rows.uuid(rs, "id"), rs.getInt("installment_no"), rs.getLong("amount_minor")))
			.list();
	}

}
