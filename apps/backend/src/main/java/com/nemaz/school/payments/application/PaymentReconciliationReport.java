package com.nemaz.school.payments.application;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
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
import com.nemaz.school.system.RateLimiter;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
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

	static final int MAX_ROWS = 50_000;

	private static final Pattern PROVIDER_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	private static final List<String> COLUMNS = List.of("payment_id", "initiated_at", "completed_at", "provider",
			"merchant_reference", "provider_reference", "status", "verification", "failure_reason", "amount_minor", "currency",
			"payable_type", "payable_id", "school_id", "country");

	private final JdbcClient jdbc;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	private final PaymentProperties props;

	PaymentReconciliationReport(JdbcClient jdbc, RateLimiter limiter, AuditLog audit, MessageSource messages,
			PaymentProperties props) {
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

	@Transactional
	public ExportFile export(CurrentUser user, LocalDate from, LocalDate to, String providerCode) {
		if (from == null || to == null || from.isAfter(to)) {
			throw ApiException.badRequest("payment.reconciliation_range_invalid");
		}
		if (ChronoUnit.DAYS.between(from, to) + 1 > this.props.reconciliationMaxDays()) {
			throw ApiException.badRequest("payment.reconciliation_range_too_long", this.props.reconciliationMaxDays());
		}
		if (providerCode != null && !PROVIDER_CODE.matcher(providerCode).matches()) {
			throw ApiException.badRequest("payment.provider_invalid");
		}
		this.limiter.consume("payment-reconciliation-export", user.userId().toString(), 10, Duration.ofMinutes(10),
				"payment.export_rate_limited", RateLimiter.FailureMode.CLOSED);
		Instant start = from.atStartOfDay(ZoneOffset.UTC).toInstant();
		Instant end = to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
		List<Line> lines = this.jdbc.sql("""
				select id, initiated_at, completed_at, provider_code, merchant_reference, provider_reference, status,
				       verification_status, failure_reason, amount_minor, currency_code, payable_type, payable_id, school_id,
				       country_code
				from payments
				where initiated_at >= :start and initiated_at < :end
				  and (cast(:provider as text) is null or provider_code = :provider)
				order by initiated_at, id
				limit :n""")
			.param("start", Timestamp.from(start))
			.param("end", Timestamp.from(end))
			.param("provider", providerCode)
			.param("n", MAX_ROWS + 1)
			.query((rs, i) -> new Line(Rows.uuid(rs, "id"), Rows.instant(rs, "initiated_at"), Rows.instant(rs, "completed_at"),
					rs.getString("provider_code"), rs.getString("merchant_reference"), rs.getString("provider_reference"),
					rs.getString("status"), rs.getString("verification_status"), rs.getString("failure_reason"),
					rs.getLong("amount_minor"), rs.getString("currency_code"), rs.getString("payable_type"),
					Rows.uuid(rs, "payable_id"), Rows.uuid(rs, "school_id"), rs.getString("country_code")))
			.list();
		if (lines.size() > MAX_ROWS) {
			throw ApiException.unprocessable("payment.export_too_large");
		}
		this.audit.record(AuditEntry.of("payment.reconciliation.export", AuditOutcome.SUCCESS)
			.metadata("from", from.toString())
			.metadata("to", to.toString())
			.metadata("provider", providerCode)
			.metadata("rows", lines.size()));
		return new ExportFile(csv(lines, LocaleContextHolder.getLocale()), "payment-reconciliation-" + from + "-" + to + ".csv");
	}

	private byte[] csv(List<Line> lines, Locale locale) {
		StringWriter out = new StringWriter();
		out.write('﻿');
		try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.DEFAULT)) {
			printer.printRecord(COLUMNS.stream().map((c) -> this.messages.getMessage("payment.reconciliation.csv." + c, null, locale)).toList());
			for (Line l : lines) {
				printer.printRecord(l.id(), l.initiatedAt(), (l.completedAt() != null) ? l.completedAt() : "", l.provider(),
						CsvCells.safe(l.merchantReference()), CsvCells.safe(l.providerReference()), l.status(), l.verification(),
						(l.failureReason() != null) ? l.failureReason() : "", l.amountMinor(), l.currency(), l.payableType(),
						l.payableId(), (l.schoolId() != null) ? l.schoolId() : "", l.country());
			}
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

}
