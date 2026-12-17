package com.nemaz.school.fees.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.payments.PayableReversal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The fee side of a reversed in-app payment (M29): platform finance marked a verified payment of a school invoice REVERSED (the money went
 * back to the payer outside the system, or a chargeback took it). The rule is the void of a manual payment, the most conservative one the
 * fee ledger has (D30 "corrected by reversal, never edited"), run inside the payment core's reversal transaction:
 * <ul>
 * <li>only a payment whose success the fees settled already (it has its receipt): before that, 409 {@code fee.reversal_not_settled}
 * (finance waits a moment and asks again; otherwise the settlement, which read the payment before the reversal, could still allocate it);</li>
 * <li>a negative allocation for each of its allocations and a REVERSAL of the credit it left, each once ({@link FeeLedger#reverseOnline});
 * the invoices settled again from their totals, so they are open again (ISSUED, PARTIALLY_PAID or OVERDUE);</li>
 * <li>refused with 409 {@code fee.credit_in_use} while the credit it left was used for another invoice or returned to the family since
 * (the school voids that use or return first, as for a manual payment's void); an invoice that no longer takes payments (cancelled) is
 * refused by the settlement (409 {@code fee.invoice_not_payable});</li>
 * <li>its receipt VOIDED with the reason {@code RETURNED}, by the finance person (the family sees it voided and the invoice open; guardians
 * never see who or why); nobody is notified, as for a void.</li>
 * </ul>
 * Lock order: the payment (the core), then the invoices (id order), then the credit account, then the receipt row.
 */
@Component
class FeePaymentReversals implements PayableReversal {

	private final JdbcClient jdbc;

	private final FeeLedger ledger;

	private final AuditLog audit;

	private final Clock clock;

	FeePaymentReversals(JdbcClient jdbc, FeeLedger ledger, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.ledger = ledger;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	public Set<String> payableTypes() {
		return InvoicePayables.TYPES;
	}

	private record Receipt(UUID id, String status) {
	}

	private Receipt receiptOf(UUID paymentId, boolean lock) {
		return this.jdbc.sql("select id, status from receipts where payment_id = :p" + (lock ? " for update" : ""))
			.param("p", paymentId)
			.query((rs, i) -> new Receipt(Rows.uuid(rs, "id"), rs.getString("status")))
			.optional()
			.orElse(null);
	}

	private Set<UUID> invoicesOf(UUID paymentId) {
		Set<UUID> invoices = new TreeSet<>(this.jdbc.sql("select distinct invoice_id from payment_allocations where payment_id = :p")
			.param("p", paymentId)
			.query(UUID.class)
			.list());
		this.jdbc.sql("select invoice_id from payments where id = :p and invoice_id is not null")
			.param("p", paymentId)
			.query(UUID.class)
			.optional()
			.ifPresent(invoices::add);
		return invoices;
	}

	@Override
	public ReversalCheck check(UUID paymentId) {
		Receipt receipt = receiptOf(paymentId, false);
		if (receipt == null) {
			return ReversalCheck.refused("fee.reversal_not_settled");
		}
		if (!this.ledger.onlineCreditUnspent(paymentId)) {
			return ReversalCheck.refused("fee.credit_in_use");
		}
		for (UUID invoice : invoicesOf(paymentId)) {
			String status = this.jdbc.sql("select status from invoices where id = :id").param("id", invoice).query(String.class).single();
			if (!Set.of("ISSUED", "PARTIALLY_PAID", "PAID", "OVERDUE").contains(status)) {
				return ReversalCheck.refused("fee.invoice_not_payable");
			}
		}
		List<String> effects = new ArrayList<>();
		boolean allocated = this.jdbc.sql("""
				select exists (select 1 from payment_allocations a where a.payment_id = :p and a.amount_minor > 0
				                 and not exists (select 1 from payment_allocations r where r.reverses_id = a.id))""")
			.param("p", paymentId)
			.query(Boolean.class)
			.single();
		if (allocated) {
			effects.add("FEE_ALLOCATIONS_REVERSED");
			effects.add("FEE_INVOICE_REOPENED");
		}
		if (this.ledger.unreversedCreditOf(paymentId) > 0) {
			effects.add("FEE_CREDIT_REVERSED");
		}
		if ("ISSUED".equals(receipt.status())) {
			effects.add("FEE_RECEIPT_VOIDED");
		}
		return ReversalCheck.allowed(effects);
	}

	@Override
	public void reverse(Reversal reversal) {
		UUID paymentId = reversal.paymentId();
		// the invoices first (the fee ledger's lock order), then the receipt: a settlement of the same payment waits for us, and we see its
		// receipt once it committed
		this.ledger.lockInvoices(invoicesOf(paymentId));
		Receipt receipt = receiptOf(paymentId, true);
		if (receipt == null) {
			throw ApiException.conflict("fee.reversal_not_settled");
		}
		Set<UUID> invoices = this.ledger.reverseOnline(paymentId, reversal.actorId());
		Instant now = this.clock.instant();
		int voided = this.jdbc.sql("""
				update receipts set status = 'VOIDED', voided_at = :at, voided_by = :by, void_reason_code = 'RETURNED'
				where id = :id and status = 'ISSUED'""")
			.param("at", Timestamp.from(now))
			.param("by", reversal.actorId())
			.param("id", receipt.id())
			.update();
		if (voided == 0 && invoices.isEmpty()) {
			return;
		}
		this.audit.record(AuditEntry.of("fees.payment.reverse", AuditOutcome.SUCCESS)
			.target("receipt", receipt.id())
			.school(reversal.schoolId())
			.metadata("paymentId", paymentId.toString())
			.metadata("invoices", invoices.size())
			.metadata("receiptVoided", voided == 1)
			.metadata("reasonCode", reversal.reasonCode()));
	}

}
