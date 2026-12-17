package com.nemaz.school.billing.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.billing.PaidInvoice;
import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the platform's administrators do with invoices ({@code platform.billing.manage}): read them and void one. Voiding a paid
 * invoice records a <b>reversal</b>: the money is returned outside the system (D37) and the subscriber loses the period it bought
 * ({@code PlatformInvoiceSubscriber#reversed}); the payment row itself stays as the provider confirmed it (reconciliation of payments,
 * M29, reads both). Voiding an open invoice just cancels it. Nothing is deleted. Also the expiry of unpaid invoices (the job).
 */
@Service
@Transactional
public class PlatformInvoiceAdmin {

	/** Why an administrator voids an invoice (a code, never text). {@code EXPIRED} is the system's own. */
	@Schema(name = "PlatformInvoiceVoidReason")
	public enum VoidReason {

		REFUNDED, MISTAKE, FRAUD, OTHER

	}

	@Schema(name = "VoidPlatformInvoiceRequest")
	public record VoidRequest(@NotNull VoidReason reasonCode) {
	}

	private final JdbcClient jdbc;

	private final DefaultPlatformInvoices invoices;

	private final SubscriberRegistry subscribers;

	private final AuditLog audit;

	private final Clock clock;

	PlatformInvoiceAdmin(JdbcClient jdbc, DefaultPlatformInvoices invoices, SubscriberRegistry subscribers, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.invoices = invoices;
		this.subscribers = subscribers;
		this.audit = audit;
		this.clock = clock;
	}

	/** Invoices newest first, optionally of one status, subscriber type, country or subscriber (keyset). Ids and amounts only: no name of a person. */
	@Transactional(readOnly = true)
	public CursorPage<PlatformInvoice> list(String status, String subscriberType, String countryCode, UUID subscriberId, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> after = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("select " + DefaultPlatformInvoices.COLUMNS + DefaultPlatformInvoices.FROM + " where (cast(:status as text) is null or i.status = :status)"
				+ " and (cast(:type as text) is null or i.subscriber_type = :type)"
				+ " and (cast(:country as text) is null or i.country_code = :country)"
				+ " and (cast(:subscriber as uuid) is null or (case i.subscriber_type when 'TUTOR' then i.tutor_id else i.school_id end) = :subscriber)"
				+ ((after != null) ? " and (i.issued_at, i.id) < (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by i.issued_at desc, i.id desc limit :limit")
			.param("status", status)
			.param("type", subscriberType)
			.param("country", (countryCode != null) ? countryCode.toUpperCase(java.util.Locale.ROOT) : null)
			.param("subscriber", subscriberId)
			.param("limit", size + 1);
		if (after != null) {
			sql = sql.param("at", Timestamp.from(DefaultPlatformInvoices.parseInstant(after.get(0)))).param("id", DefaultPlatformInvoices.parseId(after.get(1)));
		}
		return CursorPage.fromOverfetch(sql.query(DefaultPlatformInvoices::row).list(), size,
				(inv) -> Cursors.encode(inv.issuedAt().toString(), inv.id().toString()));
	}

	@Transactional(readOnly = true)
	public PlatformInvoice get(UUID id) {
		return this.jdbc.sql("select " + DefaultPlatformInvoices.COLUMNS + DefaultPlatformInvoices.FROM + " where i.id = :id")
			.param("id", id)
			.query(DefaultPlatformInvoices::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("billing.invoice_not_found"));
	}

	/** Voids an open invoice, or reverses a paid one (the subscriber takes back the period). 404, or 409 {@code billing.invoice_void}. */
	public PlatformInvoice voidInvoice(CurrentUser admin, UUID id, VoidRequest r) {
		record Locked(String type, UUID subscriber, String status, UUID planId, String planCode, String period, String country, String currency, long amount,
				String invoiceNo, UUID subscriptionId, UUID paymentId, Instant paidAt) {
		}
		// the subscriber first, then the invoice: the order every path of the module uses
		this.subscribers.lockSubscriberOf(id);
		Locked inv = this.jdbc.sql("""
				select i.subscriber_type, (case i.subscriber_type when 'TUTOR' then i.tutor_id else i.school_id end) as subscriber, i.status, i.plan_id, p.code as plan_code, i.billing_period, i.country_code, i.currency_code,
				       i.amount_minor, i.invoice_no, i.subscription_id, i.paid_payment_id, i.paid_at
				  from platform_invoices i join subscription_plans p on p.id = i.plan_id where i.id = :id for update of i""")
			.param("id", id)
			.query((rs, n) -> new Locked(rs.getString("subscriber_type"), Rows.uuid(rs, "subscriber"), rs.getString("status"), Rows.uuid(rs, "plan_id"),
					rs.getString("plan_code"), rs.getString("billing_period"), rs.getString("country_code").trim(), rs.getString("currency_code").trim(),
					rs.getLong("amount_minor"), rs.getString("invoice_no"), Rows.uuid(rs, "subscription_id"), Rows.uuid(rs, "paid_payment_id"),
					Rows.instant(rs, "paid_at")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("billing.invoice_not_found"));
		if ("VOID".equals(inv.status())) {
			throw ApiException.conflict("billing.invoice_void");
		}
		boolean reversal = "PAID".equals(inv.status());
		if (reversal && inv.subscriber() != null) {
			this.subscribers.require(inv.type()).reversed(new PaidInvoice(id, inv.invoiceNo(), inv.type(), inv.subscriber(), inv.planId(), inv.planCode(),
					inv.period(), inv.country(), inv.currency(), inv.amount(), inv.paymentId(), inv.paidAt(), inv.subscriptionId()));
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update platform_invoices set status = 'VOID', void_reason_code = :reason, voided_at = :now, voided_by = :by, updated_at = :now,
				       version = version + 1 where id = :id""")
			.param("reason", r.reasonCode().name())
			.param("now", Timestamp.from(now))
			.param("by", admin.userId())
			.param("id", id)
			.update();
		this.audit.record(AuditEntry.of(reversal ? "billing.invoice.reverse" : "billing.invoice.void", AuditOutcome.SUCCESS)
			.target("platform_invoice", id)
			.metadata("invoiceNo", inv.invoiceNo())
			.metadata("reason", r.reasonCode().name())
			.metadata("amountMinor", inv.amount())
			.metadata("currency", inv.currency()));
		return this.invoices.get(id);
	}

	/**
	 * The expiry job's pass: an invoice nobody paid by its last valid day is void ({@code EXPIRED}), unless a payment of it is still
	 * open at the provider or confirmed and not settled yet (that one is settled or ends first). A late verified success of an expired invoice is still applied.
	 * Returns how many.
	 */
	public Integer expireStale() {
		Instant now = this.clock.instant();
		List<UUID> expired = this.jdbc.sql("""
				update platform_invoices i set status = 'VOID', void_reason_code = 'EXPIRED', voided_at = :now, updated_at = :now, version = version + 1
				 where i.status in ('ISSUED', 'OVERDUE') and i.due_date < :today
				   and not\s""" + DefaultPlatformInvoices.PAYMENT_IN_PROGRESS.formatted("i.id") + """

				returning i.id""")
			.param("now", Timestamp.from(now))
			.param("today", java.sql.Date.valueOf(LocalDate.ofInstant(now, ZoneOffset.UTC)))
			.query(UUID.class)
			.list();
		for (UUID id : expired) {
			this.audit.record(AuditEntry.of("billing.invoice.expire", AuditOutcome.SUCCESS).target("platform_invoice", id));
		}
		return expired.size();
	}

}
