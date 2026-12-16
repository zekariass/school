package com.nemaz.school.billing.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Platform invoices as payables of the payment core ({@code PLATFORM_INVOICE}). What is due, its currency and the country whose
 * providers apply come from the invoice row (never from a client); the money goes to the platform's own merchant account (the
 * payable has no school). Who may pay is the subscriber module's live rule ({@code PlatformInvoiceSubscriber#mayPay}): anybody else,
 * and an unknown or void invoice, is "not found" to the core (404). A paid invoice is 409 {@code billing.nothing_due}; one past its
 * last valid day 409 {@code billing.invoice_expired}; one whose payment the provider confirmed but billing has not settled yet is
 * 409 {@code billing.payment_in_progress}, so nobody pays it twice while the settlement runs.
 */
@Component
class PlatformInvoicePayables implements PayableSource {

	private final JdbcClient jdbc;

	private final SubscriberRegistry subscribers;

	private final Clock clock;

	PlatformInvoicePayables(JdbcClient jdbc, SubscriberRegistry subscribers, Clock clock) {
		this.jdbc = jdbc;
		this.subscribers = subscribers;
		this.clock = clock;
	}

	@Override
	public Set<String> payableTypes() {
		return Set.of(PlatformInvoices.PAYABLE_TYPE);
	}

	private record Target(String type, UUID subscriber, String status, String country, long amount, String currency, LocalDate due) {
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<Payable> resolveForPayer(UUID payerId, String payableType, UUID payableId) {
		if (payerId == null || payableId == null || !PlatformInvoices.PAYABLE_TYPE.equals(payableType)) {
			return Optional.empty();
		}
		Target t = this.jdbc.sql("""
				select i.subscriber_type, (case i.subscriber_type when 'TUTOR' then i.tutor_id else i.school_id end) as subscriber, i.status, i.country_code, i.amount_minor, i.currency_code, i.due_date
				  from platform_invoices i where i.id = :id""")
			.param("id", payableId)
			.query((rs, i) -> new Target(rs.getString("subscriber_type"), Rows.uuid(rs, "subscriber"), rs.getString("status"),
					rs.getString("country_code").trim(), rs.getLong("amount_minor"), rs.getString("currency_code").trim(), Rows.date(rs, "due_date")))
			.optional()
			.orElse(null);
		if (t == null || t.subscriber() == null || !this.subscribers.of(t.type()).map((s) -> s.mayPay(payerId, t.subscriber())).orElse(false)) {
			return Optional.empty();
		}
		if ("PAID".equals(t.status())) {
			throw ApiException.conflict("billing.nothing_due");
		}
		if (!"ISSUED".equals(t.status()) && !"OVERDUE".equals(t.status())) {
			return Optional.empty();
		}
		// a payment the provider confirmed that is not settled yet; a live attempt is the core's to answer (its payer resumes it)
		boolean settling = this.jdbc.sql("""
				select exists (select 1 from payments p
				                where p.platform_invoice_id = :id and p.status = 'SUCCEEDED' and p.verification_status = 'VERIFIED'
				                  and not exists (select 1 from platform_invoice_payments x where x.payment_id = p.id))""")
			.param("id", payableId)
			.query(Boolean.class)
			.single();
		if (settling) {
			throw ApiException.conflict("billing.payment_in_progress");
		}
		if (t.due().isBefore(LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC))) {
			throw ApiException.conflict("billing.invoice_expired");
		}
		return Optional.of(new Payable(PlatformInvoices.PAYABLE_TYPE, payableId, null, t.country(), t.amount(), t.currency()));
	}

}
