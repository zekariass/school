package com.nemaz.school.attendance.application;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.CsvCells;
import com.nemaz.school.reports.CsvReportWriter;
import com.nemaz.school.reports.ReportCaps;
import com.nemaz.school.reports.ReportSource;
import com.nemaz.school.reports.ReportWriter;
import com.nemaz.school.system.RateLimiter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Attendance summary reports: marks counted per student and class over a range of school-local dates, for the teachers
 * of a class (their class) and for holders of {@code school.attendance.read} (the school, a class or a student). The CSV
 * export is audited and rate limited, UTF-8 with a byte order mark, CRLF line ends, headers in the caller's language,
 * and every text cell that a spreadsheet could read as a formula is neutralized. The teacher's notes and the absence
 * reports are not part of it.
 */
@Service
@Transactional(readOnly = true)
public class AttendanceReports {

	/** Rows a query fetches per page while a file is written. */
	private static final int PAGE = 2_000;

	static final int MAX_RANGE_DAYS = 400;

	private final AttendanceAccess access;

	private final SchoolTime time;

	private final JdbcClient jdbc;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	private final ReportCaps caps;

	AttendanceReports(AttendanceAccess access, SchoolTime time, JdbcClient jdbc, RateLimiter limiter, AuditLog audit,
			MessageSource messages, ReportCaps caps) {
		this.caps = caps;
		this.access = access;
		this.time = time;
		this.jdbc = jdbc;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
	}

	public CursorPage<AttendanceReportRow> report(CurrentUser user, UUID schoolId, UUID classId, UUID studentId,
			LocalDate from, LocalDate to, String cursor, Integer limit) {
		authorize(user, schoolId, classId);
		Range range = range(schoolId, from, to);
		int pageSize = Cursors.clampLimit(limit);
		String afterName = null;
		UUID afterStudent = null;
		UUID afterClass = null;
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 3);
			afterName = parts.get(0);
			try {
				afterStudent = UUID.fromString(parts.get(1));
				afterClass = UUID.fromString(parts.get(2));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<Sorted> rows = summaryPage(schoolId, classId, studentId, range, afterName, afterStudent, afterClass, pageSize + 1);
		return CursorPage
			.fromOverfetch(rows, pageSize,
					(r) -> Cursors.encode(r.sortName(), r.row().studentId().toString(), r.row().classId().toString()))
			.map(Sorted::row);
	}

	private List<Sorted> summaryPage(UUID schoolId, UUID classId, UUID studentId, Range range, String afterName, UUID afterStudent,
			UUID afterClass, int size) {
		return this.jdbc.sql("select * from (" + REPORT_SELECT + """
				) x where (cast(:as_an as text) is null
				           or (x.sort_name, x.student_id, x.class_id) > (cast(:as_an as text), cast(:as_as as uuid), cast(:as_ac as uuid)))
				order by x.sort_name, x.student_id, x.class_id limit :as_n""")
			.param("as_school", schoolId)
			.param("as_class", classId)
			.param("as_student", studentId)
			.param("as_from", java.sql.Date.valueOf(range.from()))
			.param("as_to", java.sql.Date.valueOf(range.to()))
			.param("as_an", afterName)
			.param("as_as", afterStudent)
			.param("as_ac", afterClass)
			.param("as_n", size)
			.query(AttendanceReports::row)
			.list();
	}

	/**
	 * The whole report as a CSV file (at most {@code school.reports.sync-row-cap} rows, 50,000 by default: above that 413 {@code attendance.export_too_large},
	 * which names the background report {@code ATTENDANCE_SUMMARY} that makes the same file without the cap, U-34).
	 */
	@Transactional
	public ExportFile export(CurrentUser user, UUID schoolId, UUID classId, UUID studentId, LocalDate from, LocalDate to) {
		authorize(user, schoolId, classId);
		this.limiter.consume("attendance-export", user.userId().toString(), 10, Duration.ofMinutes(10),
				"attendance.export_rate_limited", RateLimiter.FailureMode.OPEN);
		Range range = range(schoolId, from, to);
		ExportFile file = file("attendance-report.csv", AttendanceReportSources.SUMMARY,
				(writer) -> writeSummary(schoolId, classId, studentId, range, writer));
		auditSummary(schoolId, classId, studentId, range, file.rows(), false);
		return file;
	}

	/** The summary rows in keyset pages, in student name order: the one place they are made. */
	private void writeSummary(UUID schoolId, UUID classId, UUID studentId, Range range, ReportWriter writer) {
		Locale locale = LocaleContextHolder.getLocale();
		writer.header(List.of(text("student", locale), text("class", locale), text("marked", locale), text("present", locale),
				text("absent", locale), text("late", locale), text("excused", locale), text("left_early", locale),
				text("minutes_late", locale)));
		String afterName = null;
		UUID afterStudent = null;
		UUID afterClass = null;
		List<Sorted> page;
		do {
			page = summaryPage(schoolId, classId, studentId, range, afterName, afterStudent, afterClass, PAGE);
			for (Sorted s : page) {
				AttendanceReportRow r = s.row();
				writer.row(CsvCells.safe(r.studentName()), CsvCells.safe(r.className()), r.marked(), r.present(), r.absent(), r.late(),
						r.excused(), r.leftEarly(), r.minutesLate());
			}
			if (!page.isEmpty()) {
				Sorted last = page.getLast();
				afterName = last.sortName();
				afterStudent = last.row().studentId();
				afterClass = last.row().classId();
			}
		}
		while (page.size() == PAGE);
	}

	private void auditSummary(UUID schoolId, UUID classId, UUID studentId, Range range, long rows, boolean background) {
		AuditEntry entry = AuditEntry.of("attendance.report.export", AuditOutcome.SUCCESS)
			.target("school", schoolId)
			.school(schoolId)
			.metadata("classId", (classId != null) ? classId.toString() : null)
			.metadata("studentId", (studentId != null) ? studentId.toString() : null)
			.metadata("from", range.from().toString())
			.metadata("to", range.to().toString())
			.metadata("rows", rows);
		this.audit.record(background ? entry.metadata("background", true) : entry);
	}

	/** The synchronous download: the rows go to memory through the writer a background job uses; the row after the cap is refused. */
	private ExportFile file(String filename, String backgroundType, java.util.function.Consumer<ReportWriter> body) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		int cap = this.caps.syncRows();
		long rows;
		try (CsvReportWriter csv = new CsvReportWriter(bytes)) {
			body.accept(new ReportWriter() {
				@Override
				public void header(List<String> columns) {
					csv.header(columns);
				}

				@Override
				public void row(Object... cells) {
					if (csv.rows() >= cap) {
						throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "attendance.export_too_large")
							.with(ReportSource.TOO_LARGE_MEMBER, backgroundType);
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
		return new ExportFile(bytes.toByteArray(), filename, rows);
	}

	// --- the background reports (U-34) --------------------------------------------------------

	/** The same checks as the synchronous export: the teachers of the class, or {@code school.attendance.read} and the module on. */
	public void requireReportAccess(CurrentUser user, UUID schoolId, UUID classId) {
		authorize(user, schoolId, classId);
	}

	/** The range of a background report, completed with explicit dates (the last 30 days by default), and the slot checked. */
	public java.util.Map<String, String> normalizeParameters(UUID schoolId, java.util.Map<String, String> given) {
		checkSlot(given.get("slot"));
		Range range = range(schoolId, (given.get("from") != null) ? LocalDate.parse(given.get("from")) : null,
				(given.get("to") != null) ? LocalDate.parse(given.get("to")) : null);
		java.util.Map<String, String> normalized = new java.util.LinkedHashMap<>(given);
		normalized.put("from", range.from().toString());
		normalized.put("to", range.to().toString());
		return normalized;
	}

	/** Writes the summary report (type {@code ATTENDANCE_SUMMARY}) for a job. */
	public void generateSummary(UUID schoolId, java.util.Map<String, String> p, ReportWriter writer) {
		Range range = new Range(LocalDate.parse(p.get("from")), LocalDate.parse(p.get("to")));
		UUID classId = id(p.get("classId"));
		UUID studentId = id(p.get("studentId"));
		writeSummary(schoolId, classId, studentId, range, writer);
		auditSummary(schoolId, classId, studentId, range, writer.rows(), true);
	}

	/** Writes the per-period report (type {@code PERIOD_ATTENDANCE}) for a job. */
	public void generatePeriod(UUID schoolId, java.util.Map<String, String> p, ReportWriter writer) {
		Range range = new Range(LocalDate.parse(p.get("from")), LocalDate.parse(p.get("to")));
		UUID classId = id(p.get("classId"));
		UUID subjectId = id(p.get("subjectId"));
		writePeriod(schoolId, classId, p.get("slot"), subjectId, range, writer);
		auditPeriod(schoolId, classId, p.get("slot"), subjectId, range, writer.rows(), true);
	}

	private static UUID id(String value) {
		return (value != null) ? UUID.fromString(value) : null;
	}

	// --- per-period summary -------------------------------------------------------------------

	/**
	 * Marks counted per class, slot and subject over a range of school-local dates (the per-period summary): who may ask
	 * is the same as for {@link #report}. Rolls taken without a subject (DAY, AM, PM and periods without one) have no
	 * subject.
	 */
	public CursorPage<PeriodReportRow> periodReport(CurrentUser user, UUID schoolId, UUID classId, String slot, UUID subjectId,
			LocalDate from, LocalDate to, String cursor, Integer limit) {
		authorize(user, schoolId, classId);
		checkSlot(slot);
		Range range = range(schoolId, from, to);
		int pageSize = Cursors.clampLimit(limit);
		String afterName = null;
		UUID afterClass = null;
		String afterSlot = null;
		UUID afterSubject = null;
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 4);
			afterName = parts.get(0);
			afterSlot = parts.get(2);
			try {
				afterClass = UUID.fromString(parts.get(1));
				afterSubject = UUID.fromString(parts.get(3));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<SortedPeriod> rows = periodPage(schoolId, classId, slot, subjectId, range, afterName, afterClass, afterSlot, afterSubject,
				pageSize + 1);
		return CursorPage
			.fromOverfetch(rows, pageSize,
					(r) -> Cursors.encode(r.sortName(), r.row().classId().toString(), r.row().slot(), r.subjectKey().toString()))
			.map(SortedPeriod::row);
	}

	private List<SortedPeriod> periodPage(UUID schoolId, UUID classId, String slot, UUID subjectId, Range range, String afterName,
			UUID afterClass, String afterSlot, UUID afterSubject, int size) {
		return this.jdbc.sql("select * from (" + PERIOD_SELECT + """
				) x where (cast(:as_an as text) is null
				           or (x.sort_name, x.class_id, x.slot, x.subject_key)
				              > (cast(:as_an as text), cast(:as_ac as uuid), cast(:as_asl as text), cast(:as_asub as uuid)))
				order by x.sort_name, x.class_id, x.slot, x.subject_key limit :as_n""")
			.param("as_school", schoolId)
			.param("as_class", classId)
			.param("as_slot", slot)
			.param("as_subject", subjectId)
			.param("as_from", java.sql.Date.valueOf(range.from()))
			.param("as_to", java.sql.Date.valueOf(range.to()))
			.param("as_an", afterName)
			.param("as_ac", afterClass)
			.param("as_asl", afterSlot)
			.param("as_asub", afterSubject)
			.param("as_n", size)
			.query(AttendanceReports::periodRow)
			.list();
	}

	/**
	 * The per-period summary as a CSV file: same rules and limits as {@link #export}, audited as {@code attendance.period_report.export}
	 * (above the cap: 413 naming the background report {@code PERIOD_ATTENDANCE}).
	 */
	@Transactional
	public ExportFile exportPeriodReport(CurrentUser user, UUID schoolId, UUID classId, String slot, UUID subjectId,
			LocalDate from, LocalDate to) {
		authorize(user, schoolId, classId);
		this.limiter.consume("attendance-export", user.userId().toString(), 10, Duration.ofMinutes(10),
				"attendance.export_rate_limited", RateLimiter.FailureMode.OPEN);
		checkSlot(slot);
		Range range = range(schoolId, from, to);
		ExportFile file = file("attendance-period-report.csv", AttendanceReportSources.PERIOD,
				(writer) -> writePeriod(schoolId, classId, slot, subjectId, range, writer));
		auditPeriod(schoolId, classId, slot, subjectId, range, file.rows(), false);
		return file;
	}

	/** The per-period rows in keyset pages: the one place they are made. */
	private void writePeriod(UUID schoolId, UUID classId, String slot, UUID subjectId, Range range, ReportWriter writer) {
		Locale locale = LocaleContextHolder.getLocale();
		writer.header(List.of(text("class", locale), text("slot", locale), text("subject", locale), text("rolls", locale),
				text("students", locale), text("marked", locale), text("present", locale), text("absent", locale), text("late", locale),
				text("excused", locale), text("left_early", locale), text("minutes_late", locale)));
		String afterName = null;
		UUID afterClass = null;
		String afterSlot = null;
		UUID afterSubject = null;
		List<SortedPeriod> page;
		do {
			page = periodPage(schoolId, classId, slot, subjectId, range, afterName, afterClass, afterSlot, afterSubject, PAGE);
			for (SortedPeriod s : page) {
				PeriodReportRow r = s.row();
				writer.row(CsvCells.safe(r.className()), r.slot(), CsvCells.safe(r.subjectName()), r.rolls(), r.students(), r.marked(),
						r.present(), r.absent(), r.late(), r.excused(), r.leftEarly(), r.minutesLate());
			}
			if (!page.isEmpty()) {
				SortedPeriod last = page.getLast();
				afterName = last.sortName();
				afterClass = last.row().classId();
				afterSlot = last.row().slot();
				afterSubject = last.subjectKey();
			}
		}
		while (page.size() == PAGE);
	}

	private void auditPeriod(UUID schoolId, UUID classId, String slot, UUID subjectId, Range range, long rows, boolean background) {
		AuditEntry entry = AuditEntry.of("attendance.period_report.export", AuditOutcome.SUCCESS)
			.target("school", schoolId)
			.school(schoolId)
			.metadata("classId", (classId != null) ? classId.toString() : null)
			.metadata("slot", slot)
			.metadata("subjectId", (subjectId != null) ? subjectId.toString() : null)
			.metadata("from", range.from().toString())
			.metadata("to", range.to().toString())
			.metadata("rows", rows);
		this.audit.record(background ? entry.metadata("background", true) : entry);
	}

	private static void checkSlot(String slot) {
		if (slot != null && !slot.matches("DAY|AM|PM|P[1-8]")) {
			throw ApiException.badRequest("attendance.invalid_slot");
		}
	}

	private static final String PERIOD_SELECT = """
			select c.id as class_id, c.name as class_name, lower(c.name) as sort_name, s.slot, s.subject_id,
			       sub.name as subject_name,
			       coalesce(s.subject_id, cast('00000000-0000-0000-0000-000000000000' as uuid)) as subject_key,
			       count(distinct s.id) as rolls,
			       count(distinct r.student_id) as students,
			       count(r.id) as marked,
			       count(r.id) filter (where r.status = 'PRESENT') as present,
			       count(r.id) filter (where r.status = 'ABSENT') as absent,
			       count(r.id) filter (where r.status = 'LATE') as late,
			       count(r.id) filter (where r.status = 'EXCUSED') as excused,
			       count(r.id) filter (where r.status = 'LEFT_EARLY') as left_early,
			       coalesce(sum(r.minutes_late), 0) as minutes_late
			from attendance_sessions s
			join classes c on c.id = s.class_id
			left join subjects sub on sub.id = s.subject_id
			left join attendance_records r on r.attendance_session_id = s.id
			where s.school_id = :as_school and s.attendance_date between :as_from and :as_to
			  and (cast(:as_class as uuid) is null or s.class_id = :as_class)
			  and (cast(:as_slot as text) is null or s.slot = :as_slot)
			  and (cast(:as_subject as uuid) is null or s.subject_id = :as_subject)
			group by c.id, c.name, s.slot, s.subject_id, sub.name""";

	private static SortedPeriod periodRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new SortedPeriod(new PeriodReportRow(Rows.uuid(rs, "class_id"), rs.getString("class_name"), rs.getString("slot"),
				Rows.uuid(rs, "subject_id"), rs.getString("subject_name"), rs.getInt("rolls"), rs.getInt("students"),
				rs.getInt("marked"), rs.getInt("present"), rs.getInt("absent"), rs.getInt("late"), rs.getInt("excused"),
				rs.getInt("left_early"), rs.getLong("minutes_late")), rs.getString("sort_name"), Rows.uuid(rs, "subject_key"));
	}

	private record SortedPeriod(PeriodReportRow row, String sortName, UUID subjectKey) {
	}

	private void authorize(CurrentUser user, UUID schoolId, UUID classId) {
		if (classId != null) {
			this.access.readableClass(user, schoolId, classId);
			return;
		}
		this.access.gate().requireVisible(user, schoolId);
		this.access.requireFeature(schoolId);
		if (!this.access.reader(user, schoolId)) {
			throw ApiException.forbidden("attendance.access_denied");
		}
	}

	/** The range as dates, inclusive; defaults to the last 30 school days' worth of calendar (30 days ending today). */
	private Range range(UUID schoolId, LocalDate from, LocalDate to) {
		ZoneId zone = this.time.zoneOfSchool(schoolId);
		LocalDate end = (to != null) ? to : this.time.today(zone);
		LocalDate start = (from != null) ? from : end.minusDays(29);
		if (end.isBefore(start) || end.toEpochDay() - start.toEpochDay() > MAX_RANGE_DAYS) {
			throw ApiException.badRequest("attendance.invalid_range");
		}
		return new Range(start, end);
	}

	private record Range(LocalDate from, LocalDate to) {
	}

	private static final String REPORT_SELECT = """
			select r.student_id, u.display_name, lower(u.display_name) as sort_name, r.class_id, c.name as class_name,
			       count(*) as marked,
			       count(*) filter (where r.status = 'PRESENT') as present,
			       count(*) filter (where r.status = 'ABSENT') as absent,
			       count(*) filter (where r.status = 'LATE') as late,
			       count(*) filter (where r.status = 'EXCUSED') as excused,
			       count(*) filter (where r.status = 'LEFT_EARLY') as left_early,
			       coalesce(sum(r.minutes_late), 0) as minutes_late
			from attendance_records r
			join users u on u.id = r.student_id
			join classes c on c.id = r.class_id
			where r.school_id = :as_school and r.attendance_date between :as_from and :as_to
			  and (cast(:as_class as uuid) is null or r.class_id = :as_class)
			  and (cast(:as_student as uuid) is null or r.student_id = :as_student)
			group by r.student_id, u.display_name, r.class_id, c.name""";

	private static Sorted row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Sorted(new AttendanceReportRow(Rows.uuid(rs, "student_id"), rs.getString("display_name"),
				Rows.uuid(rs, "class_id"), rs.getString("class_name"), rs.getInt("marked"), rs.getInt("present"),
				rs.getInt("absent"), rs.getInt("late"), rs.getInt("excused"), rs.getInt("left_early"),
				rs.getLong("minutes_late")), rs.getString("sort_name"));
	}

	private record Sorted(AttendanceReportRow row, String sortName) {
	}

	private String text(String column, Locale locale) {
		return this.messages.getMessage("attendance.report.csv." + column, null, locale);
	}

	// --- shapes -----------------------------------------------------------------------------

	public record AttendanceReportRow(@NotNull UUID studentId, @NotNull String studentName, @NotNull UUID classId,
			@NotNull String className, @Schema(description = "Marks in the range (every status)") int marked, int present,
			int absent, int late, int excused, int leftEarly, @Schema(description = "Total minutes late") long minutesLate) {
	}

	@Schema(description = "Marks of one class in one slot (and subject, for a period roll) over the range")
	public record PeriodReportRow(@NotNull UUID classId, @NotNull String className, @NotNull String slot,
			@Schema(description = "The subject of a period roll; null for rolls taken without one") UUID subjectId,
			String subjectName, @Schema(description = "Rolls taken in the range") int rolls,
			@Schema(description = "Distinct students marked") int students, int marked, int present, int absent, int late,
			int excused, int leftEarly, long minutesLate) {
	}

	/** A downloadable file; {@code rows} is the number of data rows when the report counts them (0 otherwise). */
	public record ExportFile(byte[] content, String filename, long rows) {

		public ExportFile(byte[] content, String filename) {
			this(content, filename, 0);
		}

	}

}
