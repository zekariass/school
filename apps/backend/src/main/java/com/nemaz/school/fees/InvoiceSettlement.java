package com.nemaz.school.fees;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The seam between invoices (M31a) and the payment side (M22, M31b, M31c). Payments never change an invoice's totals by a delta:
 * after writing an allocation (or a reversal) the payment side adds up the allocations of the invoice and hands the <b>totals</b>
 * to {@link #settle}, which sets the paid amounts and the status from them. Calling it twice with the same totals changes nothing,
 * and a smaller total (a reversal) moves an invoice back from PAID.
 */
public interface InvoiceSettlement {

	/** The invoice as the payment side needs it; empty for an unknown id. */
	Optional<InvoiceFacts> find(UUID invoiceId);

	/**
	 * Sets the invoice's paid amount to {@code allocatedMinor} (the sum of its allocations) and each installment's paid amount to
	 * the given sums (installments not in the map get 0), then derives the status: PAID when the whole total is covered,
	 * PARTIALLY_PAID when something is, otherwise ISSUED or OVERDUE by the due date. A DRAFT, VOID or CANCELLED invoice cannot be
	 * settled (409 {@code fee.invoice_not_payable}); a negative sum, a sum above the invoice total or an installment sum above its
	 * amount is refused with 409 {@code fee.settlement_invalid} (the excess of an over-payment is a credit the payment side keeps:
	 * it passes at most the invoice total).
	 */
	InvoiceFacts settle(UUID invoiceId, long allocatedMinor, Map<UUID, Long> installmentAllocatedMinor);

	/** An invoice with its instalments. {@code status} is the invoice status code (ISSUED, PARTIALLY_PAID, PAID, OVERDUE, ...). */
	record InvoiceFacts(UUID invoiceId, UUID schoolId, UUID studentId, String currencyCode, long totalMinor, long paidMinor,
			String status, LocalDate dueDate, List<InstallmentFacts> installments) {

		public InvoiceFacts {
			installments = List.copyOf(installments);
		}

		public long balanceMinor() {
			return this.totalMinor - this.paidMinor;
		}

	}

	record InstallmentFacts(UUID installmentId, int number, LocalDate dueDate, long amountMinor, long paidMinor) {
	}

}
