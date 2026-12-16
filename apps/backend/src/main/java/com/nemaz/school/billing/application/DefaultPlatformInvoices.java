package com.nemaz.school.billing.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.billing.PlatformInvoices;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.subscriptions.PriceQuote;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues and reads the platform's invoices ({@link PlatformInvoices}). The invoice copies the quote it was given (price version,
 * currency, amount, list amount, promotion) and the database refuses to change any of it later; the number comes from a gapless
 * counter per platform and year, taken in the issuing transaction.
 */
@Service
@Transactional
class DefaultPlatformInvoices implements PlatformInvoices {

	static final String COLUMNS = """
			i.id, i.invoice_no, i.subscriber_type, i.tutor_id, i.school_id, p.code as plan_code, i.billing_period, i.country_code, i.status,
			i.period_start, i.period_end, i.currency_code, i.amount_minor, i.standard_amount_minor, i.promotional, i.issued_at, i.due_date, i.paid_at,
			i.paid_payment_id, pay.provider_code, i.subscription_id, i.void_reason_code, i.voided_at, i.student_count, i.pricing_mode,
			i.size_discount_minor, i.school_discount_minor, i.school_discount_bp""";

	/** The subscriber's own column of an invoice row {@code i}: the tutor's id or the school's. */
	static final String SUBSCRIBER = "(case i.subscriber_type when 'TUTOR' then i.tutor_id else i.school_id end)";

	/** The column that holds the subscriber of a type; anything else is a programming error. */
	static String subscriberColumn(String subscriberType) {
		return switch (subscriberType) {
			case "TUTOR" -> "tutor_id";
			case "SCHOOL" -> "school_id";
			default -> throw new IllegalArgumentException("Unknown subscriber type " + subscriberType);
		};
	}

	static final String FROM = " from platform_invoices i join subscription_plans p on p.id = i.plan_id"
			+ " left join payments pay on pay.id = i.paid_payment_id";

	/**
	 * SQL condition on an invoice id {@code %s}: a payment is initiated or pending, or succeeded and verified without a row in
	 * {@code platform_invoice_payments} (not settled yet). The one definition the expiry job, the payable and the replacement of a stale
	 * invoice share.
	 */
	static final String PAYMENT_IN_PROGRESS = """
			exists (select 1 from payments p where p.platform_invoice_id = %s
			         and (p.status in ('INITIATED', 'PENDING')
			              or (p.status = 'SUCCEEDED' and p.verification_status = 'VERIFIED'
			                  and not exists (select 1 from platform_invoice_payments x where x.payment_id = p.id))))""";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final Clock clock;

	DefaultPlatformInvoices(JdbcClient jdbc, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.clock = clock;
	}

	static PlatformInvoice row(ResultSet rs, int i) throws SQLException {
		String type = rs.getString("subscriber_type");
		UUID subscriber = "TUTOR".equals(type) ? Rows.uuid(rs, "tutor_id") : Rows.uuid(rs, "school_id");
		return new PlatformInvoice(Rows.uuid(rs, "id"), rs.getString("invoice_no"), type, subscriber, rs.getString("plan_code"),
				rs.getString("billing_period"), rs.getString("country_code").trim(), rs.getString("status"), Rows.date(rs, "period_start"),
				Rows.date(rs, "period_end"), rs.getString("currency_code").trim(), rs.getLong("amount_minor"), rs.getLong("standard_amount_minor"),
				rs.getBoolean("promotional"), Rows.instant(rs, "issued_at"), Rows.date(rs, "due_date"), Rows.instant(rs, "paid_at"),
				Rows.uuid(rs, "paid_payment_id"), rs.getString("provider_code"), Rows.uuid(rs, "subscription_id"), rs.getString("void_reason_code"),
				Rows.instant(rs, "voided_at"), rs.getObject("student_count", Integer.class), rs.getString("pricing_mode"), rs.getLong("size_discount_minor"),
				rs.getLong("school_discount_minor"), rs.getObject("school_discount_bp", Integer.class));
	}

	@Override
	public PlatformInvoice issue(String subscriberType, UUID subscriberId, PriceQuote quote, LocalDate periodStart, LocalDate periodEnd, LocalDate dueDate) {
		if (!"TUTOR".equals(subscriberType)) {
			throw new IllegalArgumentException("A school's invoice carries its size: use the issue with a Sizing");
		}
		return insert(subscriberType, subscriberId, quote, periodStart, periodEnd, dueDate, null);
	}

	@Override
	public PlatformInvoice issue(String subscriberType, UUID subscriberId, PriceQuote quote, LocalDate periodStart, LocalDate periodEnd, LocalDate dueDate,
			Sizing sizing) {
		if (!"SCHOOL".equals(subscriberType) || sizing == null) {
			throw new IllegalArgumentException("Only a school's invoice is issued with a Sizing");
		}
		if (quote.amountMinor() != quote.standardAmountMinor() - sizing.sizeDiscountMinor() - sizing.schoolDiscountMinor()) {
			throw new IllegalArgumentException("The amount of a school's invoice is its list amount less both discounts");
		}
		return insert(subscriberType, subscriberId, quote, periodStart, periodEnd, dueDate, sizing);
	}

	private PlatformInvoice insert(String subscriberType, UUID subscriberId, PriceQuote quote, LocalDate periodStart, LocalDate periodEnd, LocalDate dueDate,
			Sizing sizing) {
		if (quote.amountMinor() <= 0) {
			throw new IllegalArgumentException("An invoice to pay needs an amount above zero");
		}
		Instant now = this.clock.instant();
		UUID id = Ids.newId();
		String number = nextNumber(LocalDate.ofInstant(now, ZoneOffset.UTC).getYear());
		try {
			this.jdbc.sql("""
					insert into platform_invoices (id, invoice_no, subscriber_type, tutor_id, school_id, plan_id, price_id, country_code, billing_period,
					                               description, period_start, period_end, currency_code, amount_minor, standard_amount_minor, promotional,
					                               status, issued_at, due_date, student_count, pricing_mode, size_discount_minor, school_discount_minor,
					                               school_discount_bp, school_discount_id)
					values (:id, :no, :type, :tutor, :school, :plan, :price, :country, :period, :description, :start, :end, :currency, :amount, :standard,
					        :promo, 'ISSUED', :now, :due, :students, :mode, :sizeDiscount, :schoolDiscount, :schoolBp, :schoolDiscountId)""")
				.param("id", id)
				.param("no", number)
				.param("type", subscriberType)
				.param("tutor", "TUTOR".equals(subscriberType) ? subscriberId : null)
				.param("school", "SCHOOL".equals(subscriberType) ? subscriberId : null)
				.param("students", (sizing != null) ? sizing.studentCount() : null)
				.param("mode", (sizing != null) ? sizing.pricingMode() : null)
				.param("sizeDiscount", (sizing != null) ? sizing.sizeDiscountMinor() : 0L)
				.param("schoolDiscount", (sizing != null) ? sizing.schoolDiscountMinor() : 0L)
				.param("schoolBp", (sizing != null) ? sizing.schoolDiscountBasisPoints() : null)
				.param("schoolDiscountId", (sizing != null) ? sizing.schoolDiscountId() : null)
				.param("plan", quote.planId())
				.param("price", quote.priceId())
				.param("country", quote.countryCode())
				.param("period", quote.billingPeriod())
				.param("description", quote.planCode() + " " + quote.billingPeriod())
				.param("start", java.sql.Date.valueOf(periodStart))
				.param("end", java.sql.Date.valueOf(periodEnd))
				.param("currency", quote.currencyCode())
				.param("amount", quote.amountMinor())
				.param("standard", quote.standardAmountMinor())
				.param("promo", quote.promotional())
				.param("now", Timestamp.from(now))
				.param("due", java.sql.Date.valueOf(dueDate))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("billing.invoice_open");
		}
		this.audit.record(AuditEntry.of("billing.invoice.issue", AuditOutcome.SUCCESS)
			.target("platform_invoice", id)
			.metadata("invoiceNo", number)
			.metadata("subscriberType", subscriberType)
			.metadata("plan", quote.planCode())
			.metadata("priceId", quote.priceId().toString())
			.metadata("country", quote.countryCode())
			.metadata("currency", quote.currencyCode())
			.metadata("amountMinor", quote.amountMinor())
			.metadata("promotional", quote.promotional())
			.metadata("studentCount", (sizing != null) ? sizing.studentCount() : null)
			.metadata("pricingMode", (sizing != null) ? sizing.pricingMode() : null)
			.metadata("schoolDiscountId", (sizing != null && sizing.schoolDiscountId() != null) ? sizing.schoolDiscountId().toString() : null));
		return get(id);
	}

	/** Gapless: the upsert locks the year's row until the issuing transaction ends, so numbers follow the order of commits. */
	private String nextNumber(int year) {
		long n = this.jdbc.sql("""
				insert into platform_invoice_counters (year, last_value) values (:y, 1)
				on conflict (year) do update set last_value = platform_invoice_counters.last_value + 1
				returning last_value""")
			.param("y", year)
			.query(Long.class)
			.single();
		return String.format("PI-%d-%06d", year, n);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<PlatformInvoice> open(String subscriberType, UUID subscriberId) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " where i.subscriber_type = :type and i." + subscriberColumn(subscriberType)
				+ " = :subscriber and i.status in ('ISSUED', 'OVERDUE')")
			.param("type", subscriberType)
			.param("subscriber", subscriberId)
			.query(DefaultPlatformInvoices::row)
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean paymentInProgress(UUID invoiceId) {
		return this.jdbc.sql("select " + PAYMENT_IN_PROGRESS.formatted(":id"))
			.param("id", invoiceId)
			.query(Boolean.class)
			.single();
	}

	@Override
	public int voidOpen(String subscriberType, UUID subscriberId, String reasonCode) {
		Instant now = this.clock.instant();
		List<UUID> voided = this.jdbc.sql("update platform_invoices set status = 'VOID', void_reason_code = :reason, voided_at = :now, updated_at = :now,"
				+ " version = version + 1 where subscriber_type = :type and " + subscriberColumn(subscriberType)
				+ " = :subscriber and status in ('ISSUED', 'OVERDUE') returning id")
			.param("reason", reasonCode)
			.param("now", Timestamp.from(now))
			.param("type", subscriberType)
			.param("subscriber", subscriberId)
			.query(UUID.class)
			.list();
		for (UUID id : voided) {
			this.audit.record(AuditEntry.of("billing.invoice.void", AuditOutcome.SUCCESS).target("platform_invoice", id).metadata("reason", reasonCode));
		}
		return voided.size();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<PlatformInvoice> find(UUID invoiceId, String subscriberType, UUID subscriberId) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " where i.id = :id and i.subscriber_type = :type and i." + subscriberColumn(subscriberType) + " = :subscriber")
			.param("id", invoiceId)
			.param("type", subscriberType)
			.param("subscriber", subscriberId)
			.query(DefaultPlatformInvoices::row)
			.optional();
	}

	@Override
	@Transactional(readOnly = true)
	public CursorPage<PlatformInvoice> list(String subscriberType, UUID subscriberId, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		List<String> after = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("select " + COLUMNS + FROM + " where i.subscriber_type = :type and i." + subscriberColumn(subscriberType) + " = :subscriber"
				+ ((after != null) ? " and (i.issued_at, i.id) < (cast(:at as timestamptz), cast(:id as uuid))" : "")
				+ " order by i.issued_at desc, i.id desc limit :limit")
			.param("type", subscriberType)
			.param("subscriber", subscriberId)
			.param("limit", size + 1);
		if (after != null) {
			sql = sql.param("at", Timestamp.from(parseInstant(after.get(0)))).param("id", parseId(after.get(1)));
		}
		return CursorPage.fromOverfetch(sql.query(DefaultPlatformInvoices::row).list(), size,
				(inv) -> Cursors.encode(inv.issuedAt().toString(), inv.id().toString()));
	}

	PlatformInvoice get(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + FROM + " where i.id = :id")
			.param("id", id)
			.query(DefaultPlatformInvoices::row)
			.single();
	}

	static Instant parseInstant(String text) {
		try {
			return Instant.parse(text);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	static UUID parseId(String text) {
		try {
			return UUID.fromString(text);
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
