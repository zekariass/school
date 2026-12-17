package com.nemaz.school.billing.application;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.billing.application.PlatformInvoiceAdmin.VoidReason;
import com.nemaz.school.billing.application.PlatformInvoiceAdmin.VoidRequest;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.payments.PayableReversal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The billing side of a reversed payment of a platform invoice (M29), run inside the payment core's reversal transaction. It follows the
 * administrator's void of a PAID invoice ({@link PlatformInvoiceAdmin#voidInvoice}, rule 4 of the README) exactly, by calling it:
 * <ul>
 * <li>only a payment billing already settled ({@code platform_invoice_payments} has it): before that, 409
 * {@code billing.reversal_not_settled} (the settlement read the payment before the reversal and could still apply it);</li>
 * <li>APPLIED to an invoice still PAID by this payment: the invoice is VOID ({@code REFUNDED}) and the subscriber takes back the period it
 * bought ({@code PlatformInvoiceSubscriber#reversed}); the subscriber, then the invoice, are locked as on every path of the module;</li>
 * <li>APPLIED to an invoice a platform administrator voided already (the money was returned through billing's own void): nothing more;</li>
 * <li>SURPLUS (applied nowhere): nothing in billing; the money simply went back;</li>
 * <li>anything else (an APPLIED payment whose invoice is paid by another payment): 409 {@code billing.reversal_state}, never a guess.</li>
 * </ul>
 */
@Component
class PlatformInvoiceReversals implements PayableReversal {

	private final JdbcClient jdbc;

	private final SubscriberRegistry subscribers;

	private final PlatformInvoiceAdmin admin;

	PlatformInvoiceReversals(JdbcClient jdbc, SubscriberRegistry subscribers, PlatformInvoiceAdmin admin) {
		this.jdbc = jdbc;
		this.subscribers = subscribers;
		this.admin = admin;
	}

	@Override
	public Set<String> payableTypes() {
		return Set.of(PlatformInvoices.PAYABLE_TYPE);
	}

	private record Recorded(UUID invoiceId, String outcome, String invoiceStatus, UUID paidPaymentId) {
	}

	private Recorded recorded(UUID paymentId, boolean lockInvoice) {
		return this.jdbc.sql("""
				select r.invoice_id, r.outcome, i.status, i.paid_payment_id
				  from platform_invoice_payments r join platform_invoices i on i.id = r.invoice_id
				 where r.payment_id = :p""" + (lockInvoice ? " for update of i" : ""))
			.param("p", paymentId)
			.query((rs, n) -> new Recorded(Rows.uuid(rs, "invoice_id"), rs.getString("outcome"), rs.getString("status"),
					Rows.uuid(rs, "paid_payment_id")))
			.optional()
			.orElse(null);
	}

	/** What reversing does, or the code that refuses it. */
	private ReversalCheck decide(UUID paymentId, Recorded r) {
		if (r == null) {
			return ReversalCheck.refused("billing.reversal_not_settled");
		}
		if ("SURPLUS".equals(r.outcome())) {
			return ReversalCheck.allowed(List.of("BILLING_SURPLUS_ONLY"));
		}
		if ("VOID".equals(r.invoiceStatus())) {
			return ReversalCheck.allowed(List.of());
		}
		if ("PAID".equals(r.invoiceStatus()) && paymentId.equals(r.paidPaymentId())) {
			return ReversalCheck.allowed(List.of("BILLING_INVOICE_VOIDED", "BILLING_PERIOD_TAKEN_BACK"));
		}
		return ReversalCheck.refused("billing.reversal_state");
	}

	@Override
	public ReversalCheck check(UUID paymentId) {
		return decide(paymentId, recorded(paymentId, false));
	}

	@Override
	public void reverse(Reversal reversal) {
		Recorded before = recorded(reversal.paymentId(), false);
		if (before == null) {
			throw ApiException.conflict("billing.reversal_not_settled");
		}
		// the module's one lock order: the subscriber, then the invoice; then decide again under the locks
		this.subscribers.lockSubscriberOf(before.invoiceId());
		Recorded r = recorded(reversal.paymentId(), true);
		ReversalCheck check = decide(reversal.paymentId(), r);
		if (!check.allowed()) {
			throw ApiException.conflict(check.refusalCode());
		}
		if (check.effects().contains("BILLING_INVOICE_VOIDED")) {
			// the administrator's void of a PAID invoice, as the finance person who recorded the reversal
			CurrentUser actor = new CurrentUser(reversal.actorId(), null, Locale.ROOT, List.of());
			this.admin.voidInvoice(actor, r.invoiceId(), new VoidRequest(VoidReason.REFUNDED));
		}
	}

}
