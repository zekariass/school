package com.nemaz.school.fees.application;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.CsvCells;
import com.nemaz.school.fees.application.FeeReportAccess.Reach;
import com.nemaz.school.fees.application.FeeReportModels.AccessView;
import com.nemaz.school.fees.application.FeeReportModels.ArrearsReport;
import com.nemaz.school.fees.application.FeeReportModels.ArrearsRow;
import com.nemaz.school.fees.application.FeeReportModels.CashBook;
import com.nemaz.school.fees.application.FeeReportModels.CashEntry;
import com.nemaz.school.fees.application.FeeReportModels.CashEntrySession;
import com.nemaz.school.fees.application.FeeReportModels.CollectionReport;
import com.nemaz.school.fees.application.FeeReportModels.CollectionReturnRow;
import com.nemaz.school.fees.application.FeeReportModels.CollectionRow;
import com.nemaz.school.fees.application.FeeReportModels.CollectionTotals;
import com.nemaz.school.fees.application.FeeReportModels.ReceiptRegister;
import com.nemaz.school.fees.application.FeeReportModels.RegisterRow;
import com.nemaz.school.fees.application.FeeReportModels.StatementInvoice;
import com.nemaz.school.fees.application.FeeReportModels.StatementMovement;
import com.nemaz.school.fees.application.FeeReportModels.StudentStatement;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The fee reports (M31d, D15: no ledger, no period closing): arrears and ageing, the collection summary, the cash book per
 * recorder and day, the receipts register and a student's statement, on screen and as CSV. Who may ask and about whom is
 * {@link FeeReportAccess}; what every figure means is {@link FeeReportQueries}. Nothing is written but the audit row of an
 * export, and nothing is ever e-mailed.
 * <p>
 * A CSV export is audited ({@code fees.report.export}: the report, the range and the row count, never a name or an amount),
 * rate limited per person and failing closed (children's names with amounts), UTF-8 with a byte order mark, CRLF line ends,
 * headers and codes in the caller's language, every text cell neutralized against spreadsheet formulas, amounts as plain
 * decimals beside their currency, at most {@value #MAX_ROWS} rows.
 */
@Service
@Transactional(readOnly = true)
public class FeeReports {

	static final int MAX_ROWS = 50_000;

	static final int MAX_RANGE_DAYS = 400;

	private static final int EXPORTS_PER_WINDOW = 10;

	private static final Duration WINDOW = Duration.ofMinutes(10);

	private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

	private final FeeReportAccess access;

	private final FeeReportQueries queries;

	private final FeeAccess fees;

	private final CountryResolver countries;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	private final JdbcClient jdbc;

	private final Clock clock;

	FeeReports(FeeReportAccess access, FeeReportQueries queries, FeeAccess fees, CountryResolver countries, RateLimiter limiter,
			AuditLog audit, MessageSource messages, JdbcClient jdbc, Clock clock) {
		this.access = access;
		this.queries = queries;
		this.fees = fees;
		this.countries = countries;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** The file and its name (never a name of a child or a school in it). */
	public record ExportFile(byte[] content, String filename) {
	}

	private record Range(LocalDate from, LocalDate to) {
	}

	public AccessView access(CurrentUser user, UUID schoolId) {
		Reach reach = this.access.require(user, schoolId);
		return new AccessView(reach.scope(), reach.campuses(), this.fees.today(schoolId), zone(schoolId).getId());
	}

	// --- arrears and ageing ---------------------------------------------------------------------------

	public ArrearsReport arrears(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		Reach reach = this.access.require(user, schoolId);
		LocalDate today = this.fees.today(schoolId);
		int size = Cursors.clampLimit(limit);
		DatedId after = datedCursor(cursor);
		List<ArrearsRow> rows = this.queries.arrears(reach, today, after.date(), after.id(), size + 1);
		String next = null;
		if (rows.size() > size) {
			rows = rows.subList(0, size);
			ArrearsRow last = rows.getLast();
			next = Cursors.encode(last.dueDate().toString(), last.invoiceId().toString());
		}
		return new ArrearsReport(today, reach.scope(), this.queries.arrearsTotals(reach, today), rows, next);
	}

	@Transactional
	public ExportFile exportArrears(CurrentUser user, UUID schoolId) {
		Reach reach = this.access.require(user, schoolId);
		limit(user);
		LocalDate today = this.fees.today(schoolId);
		List<ArrearsRow> rows = bounded(this.queries.arrears(reach, today, null, null, MAX_ROWS + 1));
		Csv csv = new Csv(List.of("student", "invoice", "issued", "due", "total", "paid", "open", "days_overdue", "age", "currency"));
		for (ArrearsRow r : rows) {
			csv.row(text(r.studentName()), text(r.invoiceNumber()), r.issueDate(), r.dueDate(), csv.amount(r.totalMinor(), r.currencyCode()),
					csv.amount(r.paidMinor(), r.currencyCode()), csv.amount(r.openMinor(), r.currencyCode()), r.daysOverdue(),
					csv.code("age", r.bucket()), r.currencyCode());
		}
		return export(reach, "arrears", rows.size(), csv, "fee-arrears-" + today + ".csv", Map.of("asOf", today.toString()));
	}

	// --- collection summary ---------------------------------------------------------------------------

	public CollectionReport collections(CurrentUser user, UUID schoolId, LocalDate from, LocalDate to) {
		Reach reach = this.access.require(user, schoolId);
		Range range = range(schoolId, from, to);
		List<CollectionRow> rows = bounded(this.queries.collections(reach, zone(schoolId).getId(), range.from(), range.to(), MAX_ROWS + 1));
		List<CollectionReturnRow> returns = bounded(this.queries.returns(reach, range.from(), range.to(), MAX_ROWS + 1));
		return new CollectionReport(range.from(), range.to(), reach.scope(), totals(rows, returns), rows, returns);
	}

	@Transactional
	public ExportFile exportCollections(CurrentUser user, UUID schoolId, LocalDate from, LocalDate to) {
		Reach reach = this.access.require(user, schoolId);
		limit(user);
		Range range = range(schoolId, from, to);
		List<CollectionRow> rows = this.queries.collections(reach, zone(schoolId).getId(), range.from(), range.to(), MAX_ROWS + 1);
		List<CollectionReturnRow> returns = this.queries.returns(reach, range.from(), range.to(), MAX_ROWS + 1);
		if (rows.size() + returns.size() > MAX_ROWS) {
			throw ApiException.unprocessable("fee.report_too_large");
		}
		Csv csv = new Csv(List.of("date", "type", "method", "fee_types", "collected", "voided", "returned", "currency"));
		for (CollectionRow r : rows) {
			String types = r.keptAsCredit() ? csv.code("type", "CREDIT")
					: r.feeCategories().stream().map((c) -> csv.code("category", c)).collect(Collectors.joining(" + "));
			csv.row(r.date(), csv.code("type", "RECEIVED"), csv.code("method", r.method()), types,
					csv.amount(r.collectedMinor(), r.currencyCode()), csv.amount(r.voidedMinor(), r.currencyCode()), "", r.currencyCode());
		}
		for (CollectionReturnRow r : returns) {
			csv.row(r.date(), csv.code("type", "RETURNED"), csv.code("method", r.method()), "", "",
					csv.amount(r.voidedMinor(), r.currencyCode()), csv.amount(r.returnedMinor(), r.currencyCode()), r.currencyCode());
		}
		return export(reach, "collections", rows.size() + returns.size(), csv,
				"fee-collections-" + range.from() + "-" + range.to() + ".csv", dates(range));
	}

	private static List<CollectionTotals> totals(List<CollectionRow> rows, List<CollectionReturnRow> returns) {
		Map<String, long[]> sums = new TreeMap<>();
		for (CollectionRow r : rows) {
			long[] sum = sums.computeIfAbsent(r.currencyCode(), (c) -> new long[4]);
			sum[0] += r.collectedMinor();
			sum[1] += r.keptAsCredit() ? r.collectedMinor() : 0;
			sum[2] += r.voidedMinor();
		}
		for (CollectionReturnRow r : returns) {
			sums.computeIfAbsent(r.currencyCode(), (c) -> new long[4])[3] += r.returnedMinor();
		}
		return sums.entrySet()
			.stream()
			.map((e) -> new CollectionTotals(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3]))
			.toList();
	}

	// --- cash book ------------------------------------------------------------------------------------

	public CashBook cashBook(CurrentUser user, UUID schoolId, LocalDate from, LocalDate to, UUID recorderId, String cursor,
			Integer limit) {
		Reach reach = this.access.require(user, schoolId);
		Range range = range(schoolId, from, to);
		int size = Cursors.clampLimit(limit);
		DatedId after = datedCursor(cursor);
		List<CashEntry> entries = this.queries.cashEntries(reach, recorderId, range.from(), range.to(), after.date(), after.id(),
				size + 1);
		String next = null;
		if (entries.size() > size) {
			entries = entries.subList(0, size);
			CashEntry last = entries.getLast();
			next = Cursors.encode(last.date().toString(), last.id().toString());
		}
		return new CashBook(range.from(), range.to(), reach.scope(),
				this.queries.cashTotals(reach, recorderId, range.from(), range.to()),
				bounded(this.queries.cashDays(reach, recorderId, range.from(), range.to(), MAX_ROWS + 1)), entries, next);
	}

	@Transactional
	public ExportFile exportCashBook(CurrentUser user, UUID schoolId, LocalDate from, LocalDate to, UUID recorderId) {
		Reach reach = this.access.require(user, schoolId);
		limit(user);
		Range range = range(schoolId, from, to);
		List<CashEntry> entries = bounded(
				this.queries.cashEntries(reach, recorderId, range.from(), range.to(), null, null, MAX_ROWS + 1));
		ZoneId zone = zone(schoolId);
		List<String> columns = new ArrayList<>(List.of("date", "recorder", "type", "student", "receipt", "amount", "status",
				"single_person", "currency", "session", "session_opened", "session_status", "session_single_person"));
		if (reach.schoolWide()) {
			columns.add("session_difference");
		}
		Csv csv = new Csv(columns);
		for (CashEntry e : entries) {
			CashEntrySession session = e.session();
			List<Object> cells = new ArrayList<>(Arrays.asList(e.date(), text(e.recorderName()), csv.code("type", e.kind()),
					text(e.studentName()), text(e.receiptNumber()), csv.amount(e.amountMinor(), e.currencyCode()),
					csv.code("status", e.status()), e.singlePerson() ? csv.code("flag", "YES") : "", e.currencyCode(),
					(session != null) ? session.id() : "", (session != null) ? local(session.openedAt(), zone) : "",
					(session != null) ? csv.code("session", session.status()) : "",
					(session != null && session.singlePerson()) ? csv.code("flag", "YES") : ""));
			if (reach.schoolWide()) {
				cells.add((session != null && session.differenceMinor() != null)
						? csv.amount(session.differenceMinor(), e.currencyCode()) : "");
			}
			csv.row(cells.toArray());
		}
		Map<String, String> metadata = new LinkedHashMap<>(dates(range));
		if (recorderId != null) {
			metadata.put("recorderId", recorderId.toString());
		}
		return export(reach, "cash-book", entries.size(), csv, "fee-cash-book-" + range.from() + "-" + range.to() + ".csv", metadata);
	}

	// --- receipts register ----------------------------------------------------------------------------

	public ReceiptRegister register(CurrentUser user, UUID schoolId, Integer year, String cursor, Integer limit) {
		Reach reach = this.access.require(user, schoolId);
		int size = Cursors.clampLimit(limit);
		List<Integer> years = this.queries.receiptYears(reach);
		int chosen = year(schoolId, year, years);
		List<RegisterRow> rows = this.queries.register(reach, chosen, sequenceCursor(cursor), size + 1);
		String next = null;
		if (rows.size() > size) {
			rows = rows.subList(0, size);
			next = Cursors.encode(Long.toString(rows.getLast().sequence()));
		}
		var count = this.queries.registerCount(reach, chosen);
		Long missing = (count.counter() != null) ? count.counter() - count.receipts() : null;
		return new ReceiptRegister(chosen, years, reach.scope(), count.receipts(), count.voided(), count.first(), count.last(), missing,
				this.queries.registerTotals(reach, chosen), rows, next);
	}

	@Transactional
	public ExportFile exportRegister(CurrentUser user, UUID schoolId, Integer year) {
		Reach reach = this.access.require(user, schoolId);
		limit(user);
		int chosen = year(schoolId, year, this.queries.receiptYears(reach));
		List<RegisterRow> rows = bounded(this.queries.register(reach, chosen, 0, MAX_ROWS + 1));
		ZoneId zone = zone(schoolId);
		Csv csv = new Csv(List.of("receipt", "issued", "student", "method", "amount", "status", "voided", "void_reason", "currency"));
		for (RegisterRow r : rows) {
			csv.row(text(r.number()), local(r.issuedAt(), zone), text(r.studentName()), csv.code("method", r.method()),
					csv.amount(r.amountMinor(), r.currencyCode()), csv.code("status", r.status()), local(r.voidedAt(), zone),
					(r.voidReasonCode() != null) ? csv.code("reason", r.voidReasonCode()) : "", r.currencyCode());
		}
		return export(reach, "receipt-register", rows.size(), csv, "fee-receipts-" + chosen + ".csv",
				Map.of("year", Integer.toString(chosen)));
	}

	/** The asked year, else the newest one with receipts, else the school's current year. */
	private int year(UUID schoolId, Integer year, List<Integer> years) {
		if (year == null) {
			return years.isEmpty() ? this.fees.today(schoolId).getYear() : years.getFirst();
		}
		if (year < 2000 || year > 9999) {
			throw ApiException.badRequest("fee.report_range_invalid");
		}
		return year;
	}

	// --- student statement ----------------------------------------------------------------------------

	public StudentStatement statement(CurrentUser user, UUID schoolId, UUID studentId) {
		Reach reach = this.access.require(user, schoolId);
		this.access.requireStudent(reach, studentId);
		return build(reach, studentId);
	}

	@Transactional
	public ExportFile exportStatement(CurrentUser user, UUID schoolId, UUID studentId) {
		Reach reach = this.access.require(user, schoolId);
		limit(user);
		this.access.requireStudent(reach, studentId);
		StudentStatement statement = build(reach, studentId);
		int rows = statement.invoices().size() + statement.movements().size();
		if (rows > MAX_ROWS) {
			throw ApiException.unprocessable("fee.report_too_large");
		}
		Csv csv = new Csv(List.of("student", "date", "type", "number", "method", "amount", "paid", "open", "status", "currency"));
		String name = text(statement.studentName());
		for (StatementInvoice i : statement.invoices()) {
			csv.row(name, i.issueDate(), csv.code("type", "INVOICE"), text(i.number()), "", csv.amount(i.totalMinor(), i.currencyCode()),
					csv.amount(i.paidMinor(), i.currencyCode()), csv.amount(i.openMinor(), i.currencyCode()), csv.code("status", i.status()),
					i.currencyCode());
		}
		for (StatementMovement m : statement.movements()) {
			String method = (m.method() != null) ? csv.code("method", m.method())
					: (m.returnMethod() != null) ? csv.code("method", m.returnMethod()) : "";
			csv.row(name, m.date(), csv.code("type", m.kind()), text(m.number()), method, csv.amount(m.amountMinor(), m.currencyCode()),
					"", "", m.voided() ? csv.code("status", "VOIDED") : "", m.currencyCode());
		}
		return export(reach, "student-statement", rows, csv, "fee-statement-" + statement.asOf() + ".csv",
				Map.of("studentId", studentId.toString()));
	}

	private StudentStatement build(Reach reach, UUID studentId) {
		UUID school = reach.schoolId();
		LocalDate today = this.fees.today(school);
		List<StatementInvoice> invoices = this.queries.invoices(school, studentId);
		List<StatementMovement> movements = this.queries.movements(school, studentId, zone(school).getId());
		return new StudentStatement(studentId, this.queries.studentName(studentId), today, reach.scope(),
				this.queries.statementTotals(school, studentId, today, invoices, movements), invoices, movements);
	}

	// --- shared ---------------------------------------------------------------------------------------

	private ZoneId zone(UUID schoolId) {
		return this.countries.schoolZone(schoolId);
	}

	private void limit(CurrentUser user) {
		this.limiter.consume("fee-report-export", user.userId().toString(), EXPORTS_PER_WINDOW, WINDOW, "fee.rate_limited",
				RateLimiter.FailureMode.CLOSED);
	}

	/** Inclusive school-local dates; the default is the 30 days ending today, the longest {@value #MAX_RANGE_DAYS} days. */
	private Range range(UUID schoolId, LocalDate from, LocalDate to) {
		LocalDate end = (to != null) ? to : LocalDate.now(this.clock.withZone(zone(schoolId)));
		LocalDate start = (from != null) ? from : end.minusDays(29);
		if (end.isBefore(start) || end.toEpochDay() - start.toEpochDay() > MAX_RANGE_DAYS) {
			throw ApiException.badRequest("fee.report_range_invalid");
		}
		return new Range(start, end);
	}

	private static Map<String, String> dates(Range range) {
		Map<String, String> map = new LinkedHashMap<>();
		map.put("from", range.from().toString());
		map.put("to", range.to().toString());
		return map;
	}

	private static <T> List<T> bounded(List<T> rows) {
		if (rows.size() > MAX_ROWS) {
			throw ApiException.unprocessable("fee.report_too_large");
		}
		return rows;
	}

	private record DatedId(LocalDate date, UUID id) {
	}

	/** A cursor of a date and an id (never a name: it travels in the address of the request). */
	private static DatedId datedCursor(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return new DatedId(null, null);
		}
		List<String> parts = Cursors.decode(cursor, 2);
		try {
			return new DatedId(LocalDate.parse(parts.get(0)), UUID.fromString(parts.get(1)));
		}
		catch (IllegalArgumentException | DateTimeParseException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private static long sequenceCursor(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return 0;
		}
		try {
			return Long.parseLong(Cursors.decode(cursor, 1).getFirst());
		}
		catch (NumberFormatException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private static String text(String value) {
		return CsvCells.safe(value);
	}

	private static String local(Instant instant, ZoneId zone) {
		return (instant != null) ? LOCAL_TIME.format(instant.atZone(zone)) : "";
	}

	private ExportFile export(Reach reach, String report, int rows, Csv csv, String filename, Map<String, String> filters) {
		AuditEntry entry = AuditEntry.of("fees.report.export", AuditOutcome.SUCCESS)
			.target("school", reach.schoolId())
			.school(reach.schoolId())
			.metadata("report", report)
			.metadata("scope", reach.scope().name())
			.metadata("campusIds", reach.schoolWide() ? null
					: reach.campusIds().stream().map(UUID::toString).collect(Collectors.joining(",")))
			.metadata("rows", rows);
		for (Map.Entry<String, String> filter : filters.entrySet()) {
			entry = entry.metadata(filter.getKey(), filter.getValue());
		}
		this.audit.record(entry);
		return new ExportFile(csv.bytes(), filename);
	}

	/** One file being written, in the caller's language. */
	private final class Csv {

		private final Locale locale = LocaleContextHolder.getLocale();

		private final Map<String, Integer> minorUnits = new HashMap<>();

		private final StringWriter out = new StringWriter();

		private final CSVPrinter printer;

		Csv(List<String> columns) {
			FeeReports.this.jdbc.sql("select code, minor_units from currencies")
				.query((rs, i) -> this.minorUnits.put(rs.getString("code").trim(), rs.getInt("minor_units")))
				.list();
			this.out.write('﻿');
			try {
				this.printer = new CSVPrinter(this.out, CSVFormat.DEFAULT);
				List<String> header = new ArrayList<>();
				columns.forEach((c) -> header.add(message("fee.report.csv." + c)));
				this.printer.printRecord(header);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}

		String code(String group, Object code) {
			return message("fee.report.csv.value." + group + "." + code);
		}

		/** Minor units as a plain decimal of the currency ("1250.50"), written as a number. */
		String amount(long minor, String currency) {
			return BigDecimal.valueOf(minor, this.minorUnits.getOrDefault(currency, 2)).toPlainString();
		}

		void row(Object... cells) {
			try {
				this.printer.printRecord(cells);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}

		byte[] bytes() {
			return this.out.toString().getBytes(StandardCharsets.UTF_8);
		}

		private String message(String key) {
			return FeeReports.this.messages.getMessage(key, null, this.locale);
		}

	}

}
