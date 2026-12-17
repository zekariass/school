package com.nemaz.school.fees.application;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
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
import com.nemaz.school.reports.CsvReportWriter;
import com.nemaz.school.reports.ReportCaps;
import com.nemaz.school.reports.ReportRequest;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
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
 * decimals beside their currency, at most {@value #MAX_ROWS} rows. Above that the answer is 413 {@code fee.report_too_large} with the
 * report's code as {@code backgroundReport}: the same file is made in the background (U-34, {@link FeeReportSources}), by the same code
 * and in the same order, so the two never disagree.
 */
@Service
@Transactional(readOnly = true)
public class FeeReports {

	static final int MAX_ROWS = 50_000;

	/** Rows a query fetches per page while a file is written. */
	private static final int PAGE = 2_000;

	private static final String ARREARS = "arrears";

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

	private final ReportCaps caps;

	FeeReports(FeeReportAccess access, FeeReportQueries queries, FeeAccess fees, CountryResolver countries, RateLimiter limiter,
			AuditLog audit, MessageSource messages, JdbcClient jdbc, Clock clock, ReportCaps caps) {
		this.access = access;
		this.queries = queries;
		this.fees = fees;
		this.countries = countries;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
		this.jdbc = jdbc;
		this.clock = clock;
		this.caps = caps;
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
		return file(reach, ARREARS, "fee-arrears-" + today + ".csv", Map.of("asOf", today.toString()), true,
				(writer) -> writeArrears(reach, today, writer));
	}

	/** Every open invoice, oldest due date first, in keyset pages: the one place the arrears rows are made. */
	private void writeArrears(Reach reach, LocalDate today, ReportWriter writer) {
		Csv csv = new Csv(writer, List.of("student", "invoice", "issued", "due", "total", "paid", "open", "days_overdue", "age", "currency"));
		LocalDate afterDue = null;
		UUID afterId = null;
		List<ArrearsRow> page;
		do {
			page = this.queries.arrears(reach, today, afterDue, afterId, PAGE);
			for (ArrearsRow r : page) {
				csv.row(text(r.studentName()), text(r.invoiceNumber()), r.issueDate(), r.dueDate(), csv.amount(r.totalMinor(), r.currencyCode()),
						csv.amount(r.paidMinor(), r.currencyCode()), csv.amount(r.openMinor(), r.currencyCode()), r.daysOverdue(),
						csv.code("age", r.bucket()), r.currencyCode());
			}
			if (!page.isEmpty()) {
				afterDue = page.getLast().dueDate();
				afterId = page.getLast().invoiceId();
			}
		}
		while (page.size() == PAGE);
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
			throw tooLarge(null);
		}
		return file(reach, "collections", "fee-collections-" + range.from() + "-" + range.to() + ".csv", dates(range), false, (writer) -> {
			Csv csv = new Csv(writer, List.of("date", "type", "method", "fee_types", "collected", "voided", "returned", "currency"));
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
		});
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
		Map<String, String> metadata = new LinkedHashMap<>(dates(range));
		if (recorderId != null) {
			metadata.put("recorderId", recorderId.toString());
		}
		return file(reach, "cash-book", "fee-cash-book-" + range.from() + "-" + range.to() + ".csv", metadata, true,
				(writer) -> writeCashBook(reach, schoolId, range, recorderId, writer));
	}

	/** The cash book's entries in keyset pages: the one place its rows are made. */
	private void writeCashBook(Reach reach, UUID schoolId, Range range, UUID recorderId, ReportWriter writer) {
		ZoneId zone = zone(schoolId);
		List<String> columns = new ArrayList<>(List.of("date", "recorder", "type", "student", "receipt", "amount", "status",
				"single_person", "currency", "session", "session_opened", "session_status", "session_single_person"));
		if (reach.schoolWide()) {
			columns.add("session_difference");
		}
		Csv csv = new Csv(writer, columns);
		LocalDate afterDate = null;
		UUID afterId = null;
		List<CashEntry> page;
		do {
			page = this.queries.cashEntries(reach, recorderId, range.from(), range.to(), afterDate, afterId, PAGE);
			for (CashEntry e : page) {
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
			if (!page.isEmpty()) {
				afterDate = page.getLast().date();
				afterId = page.getLast().id();
			}
		}
		while (page.size() == PAGE);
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
		return file(reach, "receipt-register", "fee-receipts-" + chosen + ".csv", Map.of("year", Integer.toString(chosen)), true,
				(writer) -> writeRegister(reach, schoolId, chosen, writer));
	}

	/** The receipts of a year in order, voided ones included, in keyset pages: the one place its rows are made. */
	private void writeRegister(Reach reach, UUID schoolId, int year, ReportWriter writer) {
		ZoneId zone = zone(schoolId);
		Csv csv = new Csv(writer, List.of("receipt", "issued", "student", "method", "amount", "status", "voided", "void_reason", "currency"));
		long after = 0;
		List<RegisterRow> page;
		do {
			page = this.queries.register(reach, year, after, PAGE);
			for (RegisterRow r : page) {
				csv.row(text(r.number()), local(r.issuedAt(), zone), text(r.studentName()), csv.code("method", r.method()),
						csv.amount(r.amountMinor(), r.currencyCode()), csv.code("status", r.status()), local(r.voidedAt(), zone),
						(r.voidReasonCode() != null) ? csv.code("reason", r.voidReasonCode()) : "", r.currencyCode());
			}
			if (!page.isEmpty()) {
				after = page.getLast().sequence();
			}
		}
		while (page.size() == PAGE);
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
			throw tooLarge(null);
		}
		return file(reach, "student-statement", "fee-statement-" + statement.asOf() + ".csv", Map.of("studentId", studentId.toString()), false,
				(writer) -> {
					Csv csv = new Csv(writer, List.of("student", "date", "type", "number", "method", "amount", "paid", "open", "status", "currency"));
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
				});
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
			throw tooLarge(null);
		}
		return rows;
	}

	/** 413 {@code fee.report_too_large}; names the background report that makes the same file without the cap (U-34). */
	static ApiException tooLarge(String backgroundType) {
		ApiException ex = new ApiException(HttpStatus.CONTENT_TOO_LARGE, "fee.report_too_large");
		return (backgroundType != null) ? ex.with(ReportSource.TOO_LARGE_MEMBER, backgroundType) : ex;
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

	/**
	 * The synchronous download: {@code body} writes the rows into memory through the same writer a background job uses; a report that
	 * can pass the cap ({@code capped}) is refused with 413 at the row after {@link ReportCaps#syncRows()}, naming its background report.
	 */
	private ExportFile file(Reach reach, String report, String filename, Map<String, String> filters, boolean capped,
			java.util.function.Consumer<ReportWriter> body) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		long rows;
		try (CsvReportWriter csv = new CsvReportWriter(bytes)) {
			ReportWriter writer = capped ? new Capped(csv, this.caps.syncRows(), FeeReportSources.typeOf(report)) : csv;
			body.accept(writer);
			rows = writer.rows();
		}
		audit(reach, report, rows, filters, false);
		return new ExportFile(bytes.toByteArray(), filename);
	}

	/** Refuses the row after the cap, before it is written. */
	private static final class Capped implements ReportWriter {

		private final ReportWriter target;

		private final int max;

		private final String type;

		Capped(ReportWriter target, int max, String type) {
			this.target = target;
			this.max = max;
			this.type = type;
		}

		@Override
		public void header(List<String> columns) {
			this.target.header(columns);
		}

		@Override
		public void row(Object... cells) {
			if (this.target.rows() >= this.max) {
				throw tooLarge(this.type);
			}
			this.target.row(cells);
		}

		@Override
		public long rows() {
			return this.target.rows();
		}

	}

	private void audit(Reach reach, String report, long rows, Map<String, String> filters, boolean background) {
		AuditEntry entry = AuditEntry.of("fees.report.export", AuditOutcome.SUCCESS)
			.target("school", reach.schoolId())
			.school(reach.schoolId())
			.metadata("report", report)
			.metadata("scope", reach.scope().name())
			.metadata("campusIds", reach.schoolWide() ? null
					: reach.campusIds().stream().map(UUID::toString).collect(Collectors.joining(",")))
			.metadata("rows", rows);
		if (background) {
			entry = entry.metadata("background", true);
		}
		for (Map.Entry<String, String> filter : filters.entrySet()) {
			entry = entry.metadata(filter.getKey(), filter.getValue());
		}
		this.audit.record(entry);
	}

	// --- the background reports (U-34) ----------------------------------------------------------------

	/** The same checks as the synchronous export (without its rate limit: the job start has its own). */
	public void requireReach(CurrentUser user, UUID schoolId) {
		this.access.require(user, schoolId);
	}

	/** The completed parameters of a dated report: from and to explicit, validated like the synchronous endpoint. */
	public Map<String, String> datedParameters(UUID schoolId, Map<String, String> given) {
		Range range = range(schoolId, optionalDate(given.get("from")), optionalDate(given.get("to")));
		Map<String, String> normalized = new LinkedHashMap<>(given);
		normalized.putAll(dates(range));
		return normalized;
	}

	/** The year of a register report, completed with the newest year that has receipts. */
	public Map<String, String> yearParameters(CurrentUser user, UUID schoolId, Map<String, String> given) {
		Reach reach = this.access.require(user, schoolId);
		int chosen = year(schoolId, (given.get("year") != null) ? Integer.valueOf(given.get("year")) : null, this.queries.receiptYears(reach));
		Map<String, String> normalized = new LinkedHashMap<>(given);
		normalized.put("year", Integer.toString(chosen));
		return normalized;
	}

	private static LocalDate optionalDate(String value) {
		return (value != null) ? LocalDate.parse(value) : null;
	}

	/** Writes one fee report for a background job as the job's requester. */
	public void generate(String report, ReportRequest request, ReportWriter writer) {
		Reach reach = this.access.require(request.requester(), request.schoolId());
		UUID schoolId = request.schoolId();
		Map<String, String> filters = new LinkedHashMap<>(request.parameters());
		switch (report) {
			case ARREARS -> {
				LocalDate today = this.fees.today(schoolId);
				writeArrears(reach, today, writer);
				filters = new LinkedHashMap<>(Map.of("asOf", today.toString()));
			}
			case "cash-book" -> {
				Range range = range(schoolId, optionalDate(filters.get("from")), optionalDate(filters.get("to")));
				UUID recorder = (filters.get("recorderId") != null) ? UUID.fromString(filters.get("recorderId")) : null;
				writeCashBook(reach, schoolId, range, recorder, writer);
			}
			case "receipt-register" -> {
				int year = Integer.parseInt(filters.get("year"));
				request.expect(this.queries.registerCount(reach, year).receipts());
				writeRegister(reach, schoolId, year, writer);
			}
			default -> throw new IllegalArgumentException("Unknown fee report " + report);
		}
		audit(reach, report, writer.rows(), filters, true);
	}

	/** The cells of a file being written, in the language of the thread (the caller's, or the job's). */
	private final class Csv {

		private final Locale locale = LocaleContextHolder.getLocale();

		private final Map<String, Integer> minorUnits = new HashMap<>();

		private final ReportWriter target;

		Csv(ReportWriter target, List<String> columns) {
			this.target = target;
			FeeReports.this.jdbc.sql("select code, minor_units from currencies")
				.query((rs, i) -> this.minorUnits.put(rs.getString("code").trim(), rs.getInt("minor_units")))
				.list();
			List<String> header = new ArrayList<>();
			columns.forEach((c) -> header.add(message("fee.report.csv." + c)));
			target.header(header);
		}

		String code(String group, Object code) {
			return message("fee.report.csv.value." + group + "." + code);
		}

		/** Minor units as a plain decimal of the currency ("1250.50"), written as a number. */
		String amount(long minor, String currency) {
			return BigDecimal.valueOf(minor, this.minorUnits.getOrDefault(currency, 2)).toPlainString();
		}

		void row(Object... cells) {
			this.target.row(cells);
		}

		private String message(String key) {
			return FeeReports.this.messages.getMessage(key, null, this.locale);
		}

	}

}
