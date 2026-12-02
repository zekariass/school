package com.nemaz.school.grading.application;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.CsvCells;
import com.nemaz.school.grading.application.GradingAccess.ClassRights;
import com.nemaz.school.grading.application.GradingModels.GradebookStudent;
import com.nemaz.school.grading.application.MarklistModels.ComponentScore;
import com.nemaz.school.grading.application.MarklistModels.MarklistRow;
import com.nemaz.school.grading.application.MarklistModels.MarklistSheet;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultView;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultsSheet;
import com.nemaz.school.grading.application.MarklistModels.StatisticsBucket;
import com.nemaz.school.grading.application.MarklistModels.SubjectStatistics;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reports of the marklists (M40, staff only): the statistics of a subject (no name, no student id), the marklist of a subject and the
 * result sheet of a class as CSV. The files follow the platform's CSV rules: UTF-8 with a byte order mark, CRLF line ends, headers in
 * the caller's language, every text cell neutralized against spreadsheet formulas, audited (ids and counts, never a mark), rate limited
 * (fails closed: they carry children's marks) and bounded. The result sheet carries rank columns only while the school's rank visibility
 * lets the staff see ranks, and is in name order, never in rank order. Families have none of these. (The asynchronous
 * {@code report_jobs} of U-34 does not exist yet; these are synchronous like the attendance exports.)
 */
@Service
@Transactional(readOnly = true)
public class MarklistReports {

	private static final int EXPORTS_PER_WINDOW = 10;

	private static final Duration WINDOW = Duration.ofMinutes(10);

	private final MarklistService marklists;

	private final PeriodResultService results;

	private final GradingAccess access;

	private final JdbcClient jdbc;

	private final SettingsService settings;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final MessageSource messages;

	MarklistReports(MarklistService marklists, PeriodResultService results, GradingAccess access, JdbcClient jdbc, SettingsService settings,
			RateLimiter limiter, AuditLog audit, MessageSource messages) {
		this.marklists = marklists;
		this.results = results;
		this.access = access;
		this.jdbc = jdbc;
		this.settings = settings;
		this.limiter = limiter;
		this.audit = audit;
		this.messages = messages;
	}

	public record ExportFile(byte[] content, String filename) {
	}

	/** Mean, median, range, pass rate and a distribution of the subject's period scores; numbers only. */
	public SubjectStatistics statistics(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		PlanQueries.MarklistRow m = this.marklists.readable(rights, marklistId, false);
		List<BigDecimal> scores = new ArrayList<>(this.jdbc.sql("""
				select coalesce(final_score, computed_score) from period_grades
				where class_id = :class and subject_id = :subject and academic_period_id = :period and coalesce(final_score, computed_score) is not null""")
			.param("class", classId)
			.param("subject", m.subjectId())
			.param("period", m.periodId())
			.query(BigDecimal.class)
			.list());
		int pass = this.settings.getInt("grading.pass_percent", SettingScope.school(schoolId)).orElse(50);
		return statistics(marklistId, scores, pass);
	}

	/** The numbers of a list of percentage scores (pure, tested). */
	static SubjectStatistics statistics(UUID marklistId, List<BigDecimal> scores, int passPercent) {
		List<StatisticsBucket> buckets = new ArrayList<>();
		for (int from = 0; from < 100; from += 10) {
			int lo = from;
			int hi = from + 10;
			int n = (int) scores.stream().filter((s) -> s.compareTo(BigDecimal.valueOf(lo)) >= 0 && (hi == 100 ? s.compareTo(BigDecimal.valueOf(100)) <= 0 : s.compareTo(BigDecimal.valueOf(hi)) < 0)).count();
			buckets.add(new StatisticsBucket(lo, hi, n));
		}
		if (scores.isEmpty()) {
			return new SubjectStatistics(marklistId, 0, null, null, null, null, passPercent, null, buckets);
		}
		List<BigDecimal> sorted = new ArrayList<>(scores);
		sorted.sort(Comparator.naturalOrder());
		BigDecimal sum = sorted.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		int size = sorted.size();
		BigDecimal median = (size % 2 == 1) ? sorted.get(size / 2)
				: sorted.get(size / 2 - 1).add(sorted.get(size / 2)).divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
		long passed = sorted.stream().filter((s) -> s.compareTo(BigDecimal.valueOf(passPercent)) >= 0).count();
		return new SubjectStatistics(marklistId, size, sum.divide(BigDecimal.valueOf(size), 2, RoundingMode.HALF_UP), median.setScale(2, RoundingMode.HALF_UP),
				sorted.getFirst(), sorted.getLast(), passPercent, BigDecimal.valueOf(passed * 100).divide(BigDecimal.valueOf(size), 2, RoundingMode.HALF_UP), buckets);
	}

	/** The marklist of a subject as a CSV file: one row per student, a column per component, the score and the label. */
	@Transactional
	public ExportFile exportMarklist(CurrentUser user, UUID schoolId, UUID classId, UUID marklistId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		this.marklists.readable(rights, marklistId, false);
		this.limiter.consume("marklist-export", user.userId().toString(), EXPORTS_PER_WINDOW, WINDOW, "grading.export_rate_limited", RateLimiter.FailureMode.CLOSED);
		MarklistSheet sheet = this.marklists.get(user, schoolId, classId, marklistId);
		Locale locale = LocaleContextHolder.getLocale();
		StringWriter out = new StringWriter();
		out.write('﻿');
		try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.DEFAULT)) {
			List<String> header = new ArrayList<>();
			header.add(text("student", locale));
			for (MarklistModels.ComponentView c : sheet.plan().components()) {
				header.add(c.name() + " (%)");
			}
			header.add(text("score", locale));
			header.add(text("grade", locale));
			header.add(text("status", locale));
			printer.printRecord(header.stream().map(CsvCells::safe).toList());
			Map<UUID, String> names = new java.util.HashMap<>();
			for (GradebookStudent s : sheet.students()) {
				names.put(s.studentId(), s.displayName());
			}
			for (MarklistRow row : sheet.rows()) {
				List<Object> cells = new ArrayList<>();
				cells.add(CsvCells.safe(names.get(row.studentId())));
				for (ComponentScore c : row.components()) {
					cells.add((c.percent() != null) ? c.percent() : "");
				}
				cells.add((row.score() != null) ? row.score() : "");
				cells.add(CsvCells.safe(row.gradeLabel()));
				cells.add((row.periodGradeStatus() != null) ? row.periodGradeStatus().name() : "");
				printer.printRecord(cells);
			}
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		this.audit.record(AuditEntry.of("grading.marklist.export", AuditOutcome.SUCCESS)
			.target("marklist", marklistId)
			.school(schoolId)
			.metadata("classId", classId.toString())
			.metadata("rows", sheet.rows().size()));
		return new ExportFile(out.toString().getBytes(StandardCharsets.UTF_8), "marklist.csv");
	}

	/** The period results of a class as a CSV file (the class's lead and co-teachers, readers and managers); name order, ranks only where staff may see them. */
	@Transactional
	public ExportFile exportResults(CurrentUser user, UUID schoolId, UUID classId, UUID periodId) {
		ClassRights rights = this.access.classRights(user, schoolId, classId);
		if (!rights.readsEverything()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		this.limiter.consume("marklist-export", user.userId().toString(), EXPORTS_PER_WINDOW, WINDOW, "grading.export_rate_limited", RateLimiter.FailureMode.CLOSED);
		PeriodResultsSheet sheet = this.results.list(user, schoolId, classId, periodId);
		boolean ranks = sheet.rankVisibility() != MarklistModels.RankVisibility.NONE;
		Locale locale = LocaleContextHolder.getLocale();
		StringWriter out = new StringWriter();
		out.write('﻿');
		try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.DEFAULT)) {
			List<String> header = new ArrayList<>(List.of(text("student", locale), text("total", locale), text("average", locale), text("subjects", locale),
					text("grade", locale)));
			if (ranks) {
				header.add(text("rank", locale));
				header.add(text("ranked", locale));
			}
			header.addAll(List.of(text("conduct", locale), text("promotion", locale), text("comment", locale), text("status", locale)));
			printer.printRecord(header);
			for (PeriodResultView r : sheet.results()) {
				List<Object> cells = new ArrayList<>();
				cells.add(CsvCells.safe(r.displayName()));
				cells.add(blank(r.totalScore()));
				cells.add(blank(r.averageScore()));
				cells.add(blank(r.subjectsCounted()));
				cells.add(CsvCells.safe(r.gradeLabel()));
				if (ranks) {
					cells.add(blank(r.classRank()));
					cells.add(blank(r.classSize()));
				}
				cells.add(CsvCells.safe(r.conductLabel()));
				cells.add(r.promotionDecision().name());
				cells.add(CsvCells.safe(r.homeroomComment()));
				cells.add(r.status().name());
				printer.printRecord(cells);
			}
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		this.audit.record(AuditEntry.of("grading.period_results.export", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("periodId", periodId.toString())
			.metadata("rows", sheet.results().size())
			.metadata("ranks", ranks));
		return new ExportFile(out.toString().getBytes(StandardCharsets.UTF_8), "period-results.csv");
	}

	private static Object blank(Object value) {
		return (value == null) ? "" : value;
	}

	private String text(String column, Locale locale) {
		return this.messages.getMessage("grading.report.csv." + column, null, locale);
	}

}
