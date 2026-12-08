package com.nemaz.school.fees.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.application.FeeLedger.Applied;
import com.nemaz.school.fees.application.FeeLedger.Money;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.payments.PaymentFailed;
import com.nemaz.school.payments.PaymentSucceeded;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Settles in-app payments of school fees (M31b). {@link PaymentSucceeded} is delivered at least once, possibly long after a
 * {@link PaymentFailed} of the same payment (a late verified success): the handler re-reads the payment (only a SUCCEEDED, VERIFIED
 * row of a school invoice counts, never the event's own fields), locks the invoice, and does nothing when the payment already has its
 * receipt. Otherwise, in this one transaction: allocations, a credit for anything the invoice no longer asks for (a second success
 * for a settled invoice is a credit, never a second allocation), the invoice settled from its totals, the receipt and the generic
 * notices. {@link PaymentFailed} changes nothing: the invoice is still due.
 */
@Component
class FeeOnlinePayments {

	private static final Logger log = LoggerFactory.getLogger(FeeOnlinePayments.class);

	private final JdbcClient jdbc;

	private final FeeLedger ledger;

	private final FeeReceiptNotices notices;

	private final AuditLog audit;

	FeeOnlinePayments(JdbcClient jdbc, FeeLedger ledger, FeeReceiptNotices notices, AuditLog audit) {
		this.jdbc = jdbc;
		this.ledger = ledger;
		this.notices = notices;
		this.audit = audit;
	}

	/**
	 * Until this has written the payment's receipt, the invoice takes no other in-app payment ({@link InvoicePayables#SETTLING}).
	 * A failure is therefore logged at ERROR (payment id and exception class only: a database message can quote values) and
	 * rethrown, so the transaction rolls back and the event stays incomplete: the outbox delivers it again every minute
	 * ({@code EventPublicationMaintenance}) and the platform health overview counts it until it succeeds.
	 */
	@ApplicationModuleListener
	void on(PaymentSucceeded event) {
		if (InvoicePayables.TYPES.contains(event.payableType())) {
			try {
				settle(event.paymentId());
			}
			catch (RuntimeException ex) {
				log.error("Payment {} of a school invoice could not be settled ({}); its invoice takes no other in-app payment until it "
						+ "is, and the event will be delivered again", event.paymentId(), ex.getClass().getName());
				throw ex;
			}
		}
	}

	private record Paid(UUID id, String payableType, UUID payableId, UUID schoolId, UUID invoiceId, UUID payerId, long amount,
			String currency, String status, String verification) {
	}

	/**
	 * Settles one in-app payment of a school invoice, once. Joins the caller's transaction (the listener's own). Answers the receipt,
	 * or null when there is nothing (more) to do.
	 */
	UUID settle(UUID paymentId) {
		Paid paid = this.jdbc.sql("""
				select id, payable_type, payable_id, school_id, invoice_id, payer_id, amount_minor, currency_code, status, verification_status
				from payments where id = :id""")
			.param("id", paymentId)
			.query((rs, i) -> new Paid(Rows.uuid(rs, "id"), rs.getString("payable_type"), Rows.uuid(rs, "payable_id"),
					Rows.uuid(rs, "school_id"), Rows.uuid(rs, "invoice_id"), Rows.uuid(rs, "payer_id"), rs.getLong("amount_minor"),
					rs.getString("currency_code").trim(), rs.getString("status"), rs.getString("verification_status")))
			.optional()
			.orElse(null);
		if (paid == null || !InvoicePayables.TYPES.contains(paid.payableType()) || paid.invoiceId() == null
				|| !"SUCCEEDED".equals(paid.status()) || !"VERIFIED".equals(paid.verification())) {
			log.warn("Payment {} is not a verified success of a school invoice; nothing was settled", paymentId);
			return null;
		}
		this.ledger.lockInvoices(List.of(paid.invoiceId()));
		boolean done = this.jdbc.sql("select exists (select 1 from receipts where payment_id = :p)")
			.param("p", paymentId)
			.query(Boolean.class)
			.single();
		if (done) {
			return null;
		}
		UUID studentId = this.jdbc.sql("select student_id from invoices where id = :id")
			.param("id", paid.invoiceId())
			.query(UUID.class)
			.single();
		UUID firstInstallment = InvoicePayables.INSTALLMENT.equals(paid.payableType()) ? paid.payableId() : null;
		Applied applied = this.ledger.apply(new Money(paid.schoolId(), studentId, paymentId, null, paid.payerId(), ReceiptMethod.ONLINE,
				paid.amount(), paid.currency(), null), List.of(paid.invoiceId()), firstInstallment);
		this.audit.record(AuditEntry.of("fees.payment.settle", AuditOutcome.SUCCESS)
			.target("receipt", applied.receiptId())
			.school(paid.schoolId())
			.metadata("paymentId", paymentId.toString())
			.metadata("invoiceId", paid.invoiceId().toString())
			.metadata("credit", applied.creditMinor() > 0));
		this.notices.issued(applied.receiptId());
		return applied.receiptId();
	}

}
