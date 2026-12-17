package com.nemaz.school.billing.application;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.billing.PaidInvoice;
import com.nemaz.school.billing.PlatformInvoiceSubscriber;
import com.nemaz.school.billing.PlatformInvoiceSubscriber.Applied;
import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.payments.PaymentSucceeded;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Settles in-app payments of platform invoices. <b>Success comes only from the payment core</b> ({@link PaymentSucceeded}: the
 * provider's own status query confirmed amount, currency and reference, D30): this handler never trusts the event's fields, it
 * re-reads the payment and applies only a SUCCEEDED, VERIFIED payment of a platform invoice. The event is delivered at least once,
 * possibly long after a {@code PaymentFailed} of the same payment (a late success), so everything here is idempotent by payment id
 * (the primary key of {@code platform_invoice_payments}).
 * <p>
 * In one transaction: the subscriber and then the invoice are locked (always in that order), the payment recorded as APPLIED, the subscriber module extends its subscription
 * ({@link PlatformInvoiceSubscriber#settled}) and the invoice becomes PAID with the period that was really bought. A payment that
 * is not needed (the invoice was already paid by another payment, or was voided by the platform, or the amount is not the invoice's)
 * is recorded as SURPLUS, audited and applied nowhere: money is never lost and never counted twice; finance returns it outside the
 * system (D37). A failure rolls everything back and the outbox delivers the event again.
 */
@Component
class PlatformInvoiceSettlement {

	private static final Logger log = LoggerFactory.getLogger(PlatformInvoiceSettlement.class);

	private final JdbcClient jdbc;

	private final SubscriberRegistry subscribers;

	private final AuditLog audit;

	private final Clock clock;

	PlatformInvoiceSettlement(JdbcClient jdbc, SubscriberRegistry subscribers, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.subscribers = subscribers;
		this.audit = audit;
		this.clock = clock;
	}

	@ApplicationModuleListener
	void on(PaymentSucceeded event) {
		if (PlatformInvoices.PAYABLE_TYPE.equals(event.payableType())) {
			try {
				settle(event.paymentId());
			}
			catch (RuntimeException ex) {
				// ids and the exception class only: a database message can quote values
				log.error("Payment {} of a platform invoice could not be settled ({}); the event will be delivered again", event.paymentId(),
						ex.getClass().getName());
				throw ex;
			}
		}
	}

	private record Paid(UUID id, UUID invoiceId, long amount, String currency, String status, String verification, Instant completedAt) {
	}

	private record Invoice(UUID id, String invoiceNo, String type, UUID subscriber, UUID planId, String planCode, String period, String country,
			String currency, long amount, String status, String voidReason, UUID subscriptionId) {
	}

	/** Settles one payment, once; the invoice that was paid, or null when there is nothing (more) to do. Joins the caller's transaction. */
	UUID settle(UUID paymentId) {
		Paid paid = this.jdbc.sql("""
				select id, platform_invoice_id, amount_minor, currency_code, status, verification_status, completed_at
				  from payments where id = :id and payable_type = 'PLATFORM_INVOICE'""")
			.param("id", paymentId)
			.query((rs, i) -> new Paid(Rows.uuid(rs, "id"), Rows.uuid(rs, "platform_invoice_id"), rs.getLong("amount_minor"),
					rs.getString("currency_code").trim(), rs.getString("status"), rs.getString("verification_status"), Rows.instant(rs, "completed_at")))
			.optional()
			.orElse(null);
		if (paid == null || paid.invoiceId() == null || !"SUCCEEDED".equals(paid.status()) || !"VERIFIED".equals(paid.verification())) {
			log.warn("Payment {} is not a verified success of a platform invoice; nothing was settled", paymentId);
			return null;
		}
		// one lock order everywhere: the subscriber first, then the invoice (a platform administrator's void and the subscriber's own
		// changes lock in the same order, so they cannot wait for each other)
		this.subscribers.lockSubscriberOf(paid.invoiceId());
		Invoice inv = this.jdbc.sql("""
				select i.id, i.invoice_no, i.subscriber_type, (case i.subscriber_type when 'TUTOR' then i.tutor_id else i.school_id end) as subscriber, i.plan_id, p.code as plan_code, i.billing_period, i.country_code, i.currency_code,
				       i.amount_minor, i.status, i.void_reason_code, i.subscription_id
				  from platform_invoices i join subscription_plans p on p.id = i.plan_id where i.id = :id for update of i""")
			.param("id", paid.invoiceId())
			.query((rs, i) -> new Invoice(Rows.uuid(rs, "id"), rs.getString("invoice_no"), rs.getString("subscriber_type"), Rows.uuid(rs, "subscriber"),
					Rows.uuid(rs, "plan_id"), rs.getString("plan_code"), rs.getString("billing_period"), rs.getString("country_code").trim(),
					rs.getString("currency_code").trim(), rs.getLong("amount_minor"), rs.getString("status"), rs.getString("void_reason_code"),
					Rows.uuid(rs, "subscription_id")))
			.single();
		boolean done = this.jdbc.sql("select exists (select 1 from platform_invoice_payments where payment_id = :p)")
			.param("p", paymentId)
			.query(Boolean.class)
			.single();
		if (done) {
			return null;
		}
		Instant now = this.clock.instant();
		Instant paidAt = (paid.completedAt() != null) ? paid.completedAt() : now;
		boolean open = "ISSUED".equals(inv.status()) || "OVERDUE".equals(inv.status());
		boolean expired = "VOID".equals(inv.status()) && "EXPIRED".equals(inv.voidReason());
		boolean matches = paid.amount() == inv.amount() && paid.currency().equals(inv.currency());
		boolean usable = (open || expired) && matches && inv.subscriber() != null;
		recordPayment(paid, inv.id(), usable ? "APPLIED" : "SURPLUS");
		if (!usable) {
			this.audit.record(AuditEntry.of("billing.invoice.surplus_payment", AuditOutcome.SUCCESS)
				.target("platform_invoice", inv.id())
				.metadata("paymentId", paymentId.toString())
				.metadata("invoiceStatus", inv.status())
				.metadata("amountMinor", paid.amount())
				.metadata("currency", paid.currency())
				.metadata("amountMatches", matches));
			return null;
		}
		PlatformInvoiceSubscriber subscriber = this.subscribers.require(inv.type());
		Applied applied = subscriber.settled(new PaidInvoice(inv.id(), inv.invoiceNo(), inv.type(), inv.subscriber(), inv.planId(), inv.planCode(),
				inv.period(), inv.country(), inv.currency(), inv.amount(), paymentId, paidAt, null));
		this.jdbc.sql("""
				update platform_invoices set status = 'PAID', paid_at = :paidAt, paid_payment_id = :payment, subscription_id = :subscription,
				       period_start = :start, period_end = :end, updated_at = :now, version = version + 1 where id = :id""")
			.param("paidAt", Timestamp.from(paidAt))
			.param("payment", paymentId)
			.param("subscription", applied.subscriptionId())
			.param("start", Date.valueOf(applied.periodStart()))
			.param("end", Date.valueOf(applied.periodEnd()))
			.param("now", Timestamp.from(now))
			.param("id", inv.id())
			.update();
		this.audit.record(AuditEntry.of("billing.invoice.paid", AuditOutcome.SUCCESS)
			.target("platform_invoice", inv.id())
			.metadata("invoiceNo", inv.invoiceNo())
			.metadata("paymentId", paymentId.toString())
			.metadata("subscriberType", inv.type())
			.metadata("amountMinor", inv.amount())
			.metadata("currency", inv.currency())
			.metadata("subscriptionId", applied.subscriptionId().toString())
			.metadata("lateAfterVoid", expired));
		return inv.id();
	}

	private void recordPayment(Paid paid, UUID invoiceId, String outcome) {
		this.jdbc.sql("""
				insert into platform_invoice_payments (payment_id, invoice_id, outcome, amount_minor, currency_code)
				values (:payment, :invoice, :outcome, :amount, :currency)""")
			.param("payment", paid.id())
			.param("invoice", invoiceId)
			.param("outcome", outcome)
			.param("amount", paid.amount())
			.param("currency", paid.currency())
			.update();
	}

}
