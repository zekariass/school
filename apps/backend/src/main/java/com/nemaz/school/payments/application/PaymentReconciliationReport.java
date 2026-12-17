package com.nemaz.school.payments.application;

import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.CsvCells;
import com.nemaz.school.reports.CsvReportWriter;
import com.nemaz.school.reports.ReportCaps;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The manual reconciliation report (M22 step 4; automated reconciliation is M29): every payment opened in a date range, with
 * the references a provider's settlement report names, its status, verification state, amount and currency, so an operator can
 * compare the two by hand. Platform administrators only ({@code platform.payments.read}); a CSV file (UTF-8 with a byte order
 * mark, CRLF, headers in the caller's language, spreadsheet formulas neutralized); audited with the range and the row count;
 * rate limited per user, failing closed (a privileged read of money records). No payer, name, phone or checkout link is in it:
 * ids and codes only. Dates are UTC calendar days, inclusive.
 */
@Service
public class PaymentReconciliationReport {

	/** Rows a query fetches per page while a file is written. */
	private static final int PAGE = 2_000;

	private static final Pattern PROVIDER_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	private static final List<String> COLUMNS = List.of("payment_id", "initiated_at", "completed_at", "provider",
			"merchant_reference", "provider_reference", "status", "verification", "failure_reason", "amount_minor", "currency",
			"payable_type", "payable_id", "school_id", "country");

	private final JdbcClient jdbc;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	private final PaymentProperties props;

	private final ReportCaps caps;

	PaymentReconciliationReport(JdbcClient jdbc, RateLimiter limiter, AuditLog audit, MessageSource messages,
			PaymentProperties props, ReportCaps caps) {
		this.caps = caps;
		this.jdbc = jdbc;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
		this.props = props;
	}

	/** The file and its name. */
	public record ExportFile(byte[] content, String filename) {
	}

	private record Line(UUID id, Instant initiatedAt, Instant completedAt, String provider, String merchantReference,
			String providerReference, String status, String verification, String failureReason, long amountMinor,
			String currency, String payableType, UUID payableId, UUID schoolId, String country) {
	}

	/**
	 * The file; above {@code school.reports.sync-row-cap} rows (50,000 by default) 413 {@code payment.export_too_large}, which names the background report
	 * {@code PAYMENT_RECONCILIATION} that makes the same file without the cap (U-34).
	 */
	@Transactional
	public ExportFile export(CurrentUser user, LocalDate from, LocalDate to, String providerCode) {
		check(from, to, providerCode);
		this.limiter.consume("payment-reconciliation-export", user.userId().toString(), 10, Duration.ofMinutes(10),
				"payment.export_rate_limited", RateLimiter.FailureMode.CLOSED);
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		int cap = this.caps.syncRows();
		long rows;
		try (CsvReportWriter csv = new CsvReportWriter(bytes)) {
			write(from, to, providerCode, new ReportWriter() {
				@Override
				public void header(List<String> columns) {
					csv.header(columns);
				}

				@Override
				public void row(Object... cells) {
					if (csv.rows() >= cap) {
						throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "payment.export_too_large")
							.with(ReportSource.TOO_LARGE_MEMBER, PaymentReportSource.TYPE);
					}
					csv.row(cells);
				}

				@Override
				public long rows() {
					return csv.rows();
				}
			});
			rows = csv.rows();
		}
		audit(from, to, providerCode, rows, false);
		return new ExportFile(bytes.toByteArray(), "payment-reconciliation-" + from + "-" + to + ".csv");
	}

	/** 400 for a range or provider code the report refuses (the same answers for the file and the job). */
	public void check(LocalDate from, LocalDate to, String providerCode) {
		if (from == null || to == null || from.isAfter(to)) {
			throw ApiException.badRequest("payment.reconciliation_range_invalid");
		}
		if (ChronoUnit.DAYS.between(from, to) + 1 > this.props.reconciliationMaxDays()) {
			throw ApiException.badRequest("payment.reconciliation_range_too_long", this.props.reconciliationMaxDays());
		}
		if (providerCode != null && !PROVIDER_CODE.matcher(providerCode).matches()) {
			throw ApiException.badRequest("payment.provider_invalid");
		}
	}

	/** Every payment opened in the range, oldest first, in keyset pages: the one place the rows are made. */
	public void write(LocalDate from, LocalDate to, String providerCode, ReportWriter writer) {
		Locale locale = LocaleContextHolder.getLocale();
		writer.header(COLUMNS.stream().map((c) -> this.messages.getMessage("payment.reconciliation.csv." + c, null, locale)).toList());
		Instant start = from.atStartOfDay(ZoneOffset.UTC).toInstant();
		Instant end = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
		Instant afterAt = null;
		UUID afterId = null;
		List<Line> page;
		do {
			page = this.jdbc.sql("""
					select id, initiated_at, completed_at, provider_code, merchant_reference, provider_reference, status,
					       verification_status, failure_reason, amount_minor, currency_code, payable_type, payable_id, school_id,
					       country_code
					from payments
					where initiated_at >= :start and initiated_at < :end
					  and (cast(:provider as text) is null or provider_code = :provider)
					  and (cast(:after_at as timestamptz) is null or (initiated_at, id) > (cast(:after_at as timestamptz), cast(:after_id as uuid)))
					order by initiated_at, id
					limit :n""")
				.param("start", Timestamp.from(start))
				.param("end", Timestamp.from(end))
				.param("provider", providerCode)
				.param("after_at", (afterAt != null) ? Timestamp.from(afterAt) : null)
				.param("after_id", afterId)
				.param("n", PAGE)
				.query((rs, i) -> new Line(Rows.uuid(rs, "id"), Rows.instant(rs, "initiated_at"), Rows.instant(rs, "completed_at"),
						rs.getString("provider_code"), rs.getString("merchant_reference"), rs.getString("provider_reference"),
						rs.getString("status"), rs.getString("verification_status"), rs.getString("failure_reason"),
						rs.getLong("amount_minor"), rs.getString("currency_code"), rs.getString("payable_type"),
						Rows.uuid(rs, "payable_id"), Rows.uuid(rs, "school_id"), rs.getString("country_code")))
				.list();
			for (Line l : page) {
				writer.row(l.id(), l.initiatedAt(), (l.completedAt() != null) ? l.completedAt() : "", l.provider(),
						CsvCells.safe(l.merchantReference()), CsvCells.safe(l.providerReference()), l.status(), l.verification(),
						(l.failureReason() != null) ? l.failureReason() : "", l.amountMinor(), l.currency(), l.payableType(),
						l.payableId(), (l.schoolId() != null) ? l.schoolId() : "", l.country());
			}
			if (!page.isEmpty()) {
				afterAt = page.getLast().initiatedAt();
				afterId = page.getLast().id();
			}
		}
		while (page.size() == PAGE);
	}

	public void audit(LocalDate from, LocalDate to, String providerCode, long rows, boolean background) {
		AuditEntry entry = AuditEntry.of("payment.reconciliation.export", AuditOutcome.SUCCESS)
			.metadata("from", from.toString())
			.metadata("to", to.toString())
			.metadata("provider", providerCode)
			.metadata("rows", rows);
		this.audit.record(background ? entry.metadata("background", true) : entry);
	}

}
