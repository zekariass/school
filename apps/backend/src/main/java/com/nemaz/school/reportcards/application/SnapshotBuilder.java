package com.nemaz.school.reportcards.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.common.calendar.EthiopianCalendar;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.PublishedResults;
import com.nemaz.school.grading.PublishedResults.Standing;
import com.nemaz.school.grading.PublishedResults.StudentPeriod;
import com.nemaz.school.grading.PublishedResults.SubjectResult;
import com.nemaz.school.reportcards.infrastructure.DocumentFonts;
import com.nemaz.school.reportcards.infrastructure.DocumentRenderer;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Area;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Decision;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.SchoolBlock;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.StudentBlock;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.SubjectRow;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Summary;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.YearBlock;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Takes the snapshot of a document: the identification of the school and the student, and the <b>published</b> results
 * ({@code grading.PublishedResults}), formatted exactly as they will be printed.
 *
 * <ul>
 * <li>A period appears only when the student has a published period result for it. A report card is one class and period, with
 * the published total and average. A transcript lays out academic years: every period of a year has its column; a subject's
 * average of the year, the year's total, average and rank are printed only when every period of the year is published and (for
 * the averages) the subject has a mark in each.</li>
 * <li>No pass mark and no promotion rule is applied: the completion sentence prints the decision the school recorded.</li>
 * <li>Rank: a transcript prints it whatever the school's on-screen setting (owner decision D50); a report card only while the
 * school lets families see their own rank.</li>
 * <li>Every text is normalized and checked against the printed font; a character without a glyph refuses the document.</li>
 * </ul>
 */
@Component
class SnapshotBuilder {

	private static final String ETHIOPIAN = "ETHIOPIAN";

	private final JdbcClient jdbc;

	private final PublishedResults results;

	private final SettingsService settings;

	private final DocumentRenderer renderer;

	private final DocumentFonts fonts;

	SnapshotBuilder(JdbcClient jdbc, PublishedResults results, SettingsService settings, DocumentRenderer renderer, DocumentFonts fonts) {
		this.jdbc = jdbc;
		this.results = results;
		this.settings = settings;
		this.renderer = renderer;
		this.fonts = fonts;
	}

	/** The layout values of a template (its JSON). */
	record Layout(String calendar, String language, int yearsPerPage, int minSubjectRows, int averageDecimals, int summaryDecimals,
			int markScale, List<String> authorityLines, List<String> areaLines, boolean photoBox, boolean showTeacherComments) {
	}

	record Template(UUID id, String code, String documentType, int version, Layout layout, boolean showsRank) {
	}

	/** What a document is about. A report card names a class and period, a transcript its academic years (empty: all). */
	record Subject(UUID schoolId, UUID studentId, UUID classId, UUID academicPeriodId, List<UUID> academicYearIds, String serialNo,
			UUID preparerId, LocalDate preparedOn) {
	}

	private record Context(UUID schoolId, UUID studentId, Template template, String language, String calendar) {
	}

	private record School(String name, String calendar, String phone, UUID addressId) {
	}

	private record Person(String name, LocalDate dateOfBirth, String gender) {
	}

	private record Enrollment(String studentNumber, LocalDate admissionOn, String status, LocalDate leftOn) {
	}

	private record YearInfo(UUID id, LocalDate startsOn, LocalDate endsOn) {
	}

	private record PeriodInfo(UUID id, String name, int sequence) {
	}

	private record ClassInfo(String name, String gradeName) {
	}

	/** Empty when there is no published result to put on the document. */
	Optional<DocumentSnapshot> build(Template template, String language, Subject subject) {
		School school = this.jdbc.sql("select name, default_calendar_code, phone_e164, address_id from schools where id = :id")
			.param("id", subject.schoolId())
			.query((rs, i) -> new School(rs.getString("name"), rs.getString("default_calendar_code"), rs.getString("phone_e164"),
					Rows.uuid(rs, "address_id")))
			.single();
		String calendar = (template.layout().calendar() != null) ? template.layout().calendar() : school.calendar();
		Context context = new Context(subject.schoolId(), subject.studentId(), template, language, calendar);
		boolean transcript = "TRANSCRIPT".equals(template.documentType());
		boolean showRank = template.showsRank() && (transcript || this.results.familiesSeeRank(subject.schoolId()));
		List<StudentPeriod> periods = this.results.studentPeriods(subject.schoolId(), subject.studentId());

		List<YearBlock> years = new ArrayList<>();
		Decision decision = new Decision("NONE", null);
		String comment = null;
		if (transcript) {
			Map<UUID, List<StudentPeriod>> byYear = periods.stream()
				.collect(Collectors.groupingBy(StudentPeriod::academicYearId, LinkedHashMap::new, Collectors.toList()));
			List<UUID> wanted = subject.academicYearIds().isEmpty() ? List.copyOf(byYear.keySet()) : subject.academicYearIds();
			if (!byYear.keySet().containsAll(wanted)) {
				throw ApiException.badRequest("reportcards.year_invalid");
			}
			if (wanted.isEmpty()) {
				return Optional.empty();
			}
			List<YearInfo> infos = years(subject.schoolId(), wanted);
			for (YearInfo info : infos) {
				List<StudentPeriod> published = byYear.get(info.id());
				years.add(transcriptYear(context, info, published, showRank));
				decision = decisionOf(context, info, published);
			}
		}
		else {
			StudentPeriod own = periods.stream()
				.filter((p) -> p.academicPeriodId().equals(subject.academicPeriodId()) && p.classId().equals(subject.classId()))
				.findFirst()
				.orElse(null);
			if (own == null) {
				return Optional.empty();
			}
			YearInfo info = years(subject.schoolId(), List.of(own.academicYearId())).getFirst();
			years.add(reportCardYear(context, info, own, showRank));
			decision = decisionOf(context, info, List.of(own));
			comment = print(own.homeroomComment());
		}

		Person person = person(subject.studentId());
		Enrollment enrollment = enrollment(subject.schoolId(), subject.studentId());
		boolean left = enrollment.leftOn() != null && !"ACTIVE".equals(enrollment.status()) && !"PENDING".equals(enrollment.status());
		StudentBlock student = new StudentBlock(person.name(), person.gender(),
				(person.dateOfBirth() == null || person.dateOfBirth().isAfter(subject.preparedOn())) ? null
						: Integer.toString(Period.between(person.dateOfBirth(), subject.preparedOn()).getYears()),
				print(enrollment.studentNumber()), (enrollment.admissionOn() == null) ? null : yearOf(context, enrollment.admissionOn()),
				left ? yearOf(context, enrollment.leftOn()) : null);

		List<String> authority = new ArrayList<>();
		for (String line : template.layout().authorityLines()) {
			if (line.startsWith("AREA:")) {
				String name = area(school.addressId(), Integer.parseInt(line.substring(5)), language);
				if (name != null) {
					authority.add(name);
				}
			}
			else if (line.startsWith("LABEL:")) {
				authority.add(this.renderer.text(language, "authority." + line.substring(6)));
			}
		}
		List<Area> areas = new ArrayList<>();
		for (String line : template.layout().areaLines()) {
			String[] parts = line.split(":", 2);
			areas.add(new Area(parts[1], area(school.addressId(), Integer.parseInt(parts[0]), language)));
		}
		String phone = setting("reportcards.contact_phone", subject.schoolId());
		SchoolBlock block = new SchoolBlock(print(school.name()), areas, (phone != null) ? phone : print(school.phone()),
				setting("reportcards.contact_po_box", subject.schoolId()), setting("reportcards.contact_fax", subject.schoolId()));

		return Optional.of(new DocumentSnapshot(1, template.documentType(), template.code(), template.version(), language, calendar,
				authority, block, student, subject.serialNo(), date(context, subject.preparedOn()), personName(subject.preparerId()), years,
				decision, showRank, comment, template.layout().markScale(), template.layout().yearsPerPage(),
				template.layout().minSubjectRows(), template.layout().photoBox(), template.layout().showTeacherComments()));
	}

	/** The name of a person as it is printed. */
	String personName(UUID userId) {
		return person(userId).name();
	}

	/** A date as the document writes it, in its calendar. */
	String date(String calendar, String language, LocalDate date) {
		if (ETHIOPIAN.equals(calendar)) {
			EthiopianCalendar.Civil civil = EthiopianCalendar.toEthiopian(date);
			return this.renderer.text(language, "year_ec",
					String.format(java.util.Locale.ROOT, "%02d/%02d/%d", civil.day(), civil.month(), civil.year()));
		}
		return String.format(java.util.Locale.ROOT, "%02d/%02d/%d", date.getDayOfMonth(), date.getMonthValue(), date.getYear());
	}

	private String date(Context context, LocalDate date) {
		return date(context.calendar(), context.language(), date);
	}

	private String yearOf(Context context, LocalDate date) {
		if (ETHIOPIAN.equals(context.calendar())) {
			return this.renderer.text(context.language(), "year_ec", Integer.toString(EthiopianCalendar.toEthiopian(date).year()));
		}
		return Integer.toString(date.getYear());
	}

	/** An academic year as one calendar year (the one its middle falls in), or {@code 2025/26} in the Gregorian calendar. */
	private String yearLabel(Context context, YearInfo year) {
		if (ETHIOPIAN.equals(context.calendar())) {
			return yearOf(context, year.startsOn().plusDays(ChronoUnit.DAYS.between(year.startsOn(), year.endsOn()) / 2));
		}
		int from = year.startsOn().getYear();
		int to = year.endsOn().getYear();
		return (from == to) ? Integer.toString(from) : from + "/" + String.format(java.util.Locale.ROOT, "%02d", to % 100);
	}

	// --- the results ------------------------------------------------------------------------------------------

	private YearBlock transcriptYear(Context context, YearInfo year, List<StudentPeriod> published, boolean showRank) {
		List<PeriodInfo> periods = periods(context.schoolId(), year.id());
		// the class of a period: the home room when there are several; the class of the year: that of its latest published period
		Map<UUID, StudentPeriod> byPeriod = new LinkedHashMap<>();
		for (StudentPeriod p : published) {
			byPeriod.merge(p.academicPeriodId(), p, (a, b) -> (b.homeroom() || !a.homeroom()) ? b : a);
		}
		StudentPeriod latest = null;
		for (PeriodInfo period : periods) {
			latest = byPeriod.getOrDefault(period.id(), latest);
		}
		Map<UUID, List<SubjectResult>> bySubject = this.results.subjectResults(context.schoolId(), context.studentId(), byPeriod.keySet())
			.stream()
			.collect(Collectors.groupingBy(SubjectResult::subjectId, LinkedHashMap::new, Collectors.toList()));
		int averageDecimals = context.template().layout().averageDecimals();
		boolean complete = periods.stream().allMatch((p) -> byPeriod.containsKey(p.id()));

		List<SubjectRow> rows = new ArrayList<>();
		List<List<BigDecimal>> columns = new ArrayList<>();
		periods.forEach((p) -> columns.add(new ArrayList<>()));
		List<BigDecimal> averages = new ArrayList<>();
		boolean everyAverage = complete;
		for (Map.Entry<UUID, List<SubjectResult>> subject : bySubject.entrySet()) {
			List<String> marks = new ArrayList<>();
			BigDecimal sum = BigDecimal.ZERO;
			int count = 0;
			for (int i = 0; i < periods.size(); i++) {
				UUID period = periods.get(i).id();
				StudentPeriod main = byPeriod.get(period);
				SubjectResult result = subject.getValue()
					.stream()
					.filter((r) -> r.academicPeriodId().equals(period) && r.score() != null)
					.min(Comparator.comparing((SubjectResult r) -> r.classId().equals(main.classId()) ? 0 : 1))
					.orElse(null);
				if (result == null) {
					marks.add(null);
					continue;
				}
				marks.add(number(result.score()));
				columns.get(i).add(result.score());
				sum = sum.add(result.score());
				count++;
			}
			if (count == 0) {
				continue;
			}
			BigDecimal average = (periods.size() > 1 && count == periods.size())
					? sum.divide(BigDecimal.valueOf(count), averageDecimals, RoundingMode.HALF_UP) : null;
			if (average == null) {
				everyAverage = false;
			}
			else {
				averages.add(average);
			}
			rows.add(new SubjectRow(subject.getKey(), print(subject.getValue().getFirst().subjectName()), marks,
					(average == null) ? null : number(average), null));
		}

		List<Summary> summaries = new ArrayList<>();
		for (int i = 0; i < periods.size(); i++) {
			StudentPeriod main = byPeriod.get(periods.get(i).id());
			String rank = (main != null && showRank)
					? this.results.periodStanding(context.schoolId(), main.classId(), main.academicPeriodId(), context.studentId())
						.map((s) -> Integer.toString(s.rank()))
						.orElse(null)
					: null;
			summaries.add(summary(columns.get(i), context.template().layout().summaryDecimals(), rank));
		}
		Summary yearSummary = null;
		if (periods.size() > 1) {
			String rank = (complete && showRank)
					? this.results.combinedStanding(context.schoolId(), latest.classId(), periods.stream().map(PeriodInfo::id).toList(),
							context.studentId()).map((s) -> Integer.toString(s.rank())).orElse(null)
					: null;
			yearSummary = summary(everyAverage ? averages : List.of(), context.template().layout().summaryDecimals(), rank);
		}
		String conduct = null;
		for (PeriodInfo period : periods) {
			StudentPeriod main = byPeriod.get(period.id());
			if (main != null && main.conductLabel() != null) {
				conduct = main.conductLabel();
			}
		}
		ClassInfo cls = classInfo(context.schoolId(), latest.classId());
		return new YearBlock(year.id(), yearLabel(context, year), cls.gradeName(), cls.name(),
				periods.stream().map((p) -> print(p.name())).toList(), periods.size() > 1, rows, summaries, yearSummary, print(conduct));
	}

	private YearBlock reportCardYear(Context context, YearInfo year, StudentPeriod own, boolean showRank) {
		PeriodInfo period = periods(context.schoolId(), year.id()).stream()
			.filter((p) -> p.id().equals(own.academicPeriodId()))
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("A period result outside its academic year"));
		List<SubjectRow> rows = this.results.subjectResults(context.schoolId(), context.studentId(), List.of(period.id()))
			.stream()
			.filter((r) -> r.classId().equals(own.classId()) && r.score() != null)
			.map((r) -> new SubjectRow(r.subjectId(), print(r.subjectName()), List.of(number(r.score())), null,
					context.template().layout().showTeacherComments() ? print(r.teacherComment()) : null))
			.toList();
		String rank = null;
		if (showRank) {
			rank = this.results.periodStanding(context.schoolId(), own.classId(), period.id(), context.studentId())
				.map((Standing s) -> s.rank() + " / " + s.size())
				.orElse(null);
		}
		Summary summary = new Summary((own.totalScore() == null) ? null : number(own.totalScore()), (own.averageScore() == null) ? null
				: own.averageScore().setScale(context.template().layout().summaryDecimals(), RoundingMode.HALF_UP).toPlainString(), rank);
		ClassInfo cls = classInfo(context.schoolId(), own.classId());
		return new YearBlock(year.id(), yearLabel(context, year), cls.gradeName(), cls.name(), List.of(print(period.name())), false, rows,
				List.of(summary), null, print(own.conductLabel()));
	}

	/** The decision recorded with the year's last period (NONE while that period is not published or nothing was recorded). */
	private Decision decisionOf(Context context, YearInfo year, List<StudentPeriod> published) {
		UUID last = periods(context.schoolId(), year.id()).getLast().id();
		StudentPeriod end = published.stream()
			.filter((p) -> p.academicPeriodId().equals(last))
			.reduce((a, b) -> (b.homeroom() || !a.homeroom()) ? b : a)
			.orElse(null);
		if (end == null) {
			return new Decision("NONE", null);
		}
		ClassInfo cls = classInfo(context.schoolId(), end.classId());
		return new Decision(Objects.requireNonNullElse(end.promotionDecision(), "NONE"),
				(cls.gradeName() != null) ? cls.gradeName() : cls.name());
	}

	private static Summary summary(List<BigDecimal> values, int decimals, String rank) {
		if (values.isEmpty()) {
			return new Summary(null, null, rank);
		}
		BigDecimal total = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		return new Summary(number(total), total.divide(BigDecimal.valueOf(values.size()), decimals, RoundingMode.HALF_UP).toPlainString(), rank);
	}

	/** A mark without needless zeros: 70, 59.5. */
	private static String number(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}

	// --- what the other tables say -------------------------------------------------------------------------------

	private Person person(UUID userId) {
		return this.jdbc.sql("select given_name, middle_name, family_name, display_name, date_of_birth, gender from users where id = :id")
			.param("id", userId)
			.query((rs, i) -> {
				String full = java.util.stream.Stream
					.of(rs.getString("given_name"), rs.getString("middle_name"), rs.getString("family_name"))
					.filter((part) -> part != null && !part.isBlank())
					.collect(Collectors.joining(" "));
				Date dob = rs.getDate("date_of_birth");
				String gender = rs.getString("gender");
				return new Person(print(full.isBlank() ? rs.getString("display_name") : full), (dob == null) ? null : dob.toLocalDate(),
						("MALE".equals(gender) || "FEMALE".equals(gender) || "OTHER".equals(gender)) ? gender : null);
			})
			.single();
	}

	private Enrollment enrollment(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("""
				select student_number, admission_on, status, left_on from school_students where school_id = :school and student_id = :student
				order by status in ('ACTIVE', 'PENDING') desc, created_at desc, id limit 1""")
			.param("school", schoolId)
			.param("student", studentId)
			.query((rs, i) -> {
				Date admission = rs.getDate("admission_on");
				Date left = rs.getDate("left_on");
				return new Enrollment(rs.getString("student_number"), (admission == null) ? null : admission.toLocalDate(), rs.getString("status"),
						(left == null) ? null : left.toLocalDate());
			})
			.optional()
			.orElse(new Enrollment(null, null, "ACTIVE", null));
	}

	private List<YearInfo> years(UUID schoolId, List<UUID> ids) {
		return this.jdbc.sql("select id, starts_on, ends_on from academic_years where school_id = :school and id in (:ids) order by starts_on, id")
			.param("school", schoolId)
			.param("ids", ids)
			.query((rs, i) -> new YearInfo(Rows.uuid(rs, "id"), rs.getDate("starts_on").toLocalDate(), rs.getDate("ends_on").toLocalDate()))
			.list();
	}

	private List<PeriodInfo> periods(UUID schoolId, UUID yearId) {
		return this.jdbc.sql("""
				select id, name, sequence from academic_periods where school_id = :school and academic_year_id = :year order by sequence""")
			.param("school", schoolId)
			.param("year", yearId)
			.query((rs, i) -> new PeriodInfo(Rows.uuid(rs, "id"), rs.getString("name"), rs.getInt("sequence")))
			.list();
	}

	private ClassInfo classInfo(UUID schoolId, UUID classId) {
		return this.jdbc.sql("""
				select c.name, g.name as grade_name from classes c
				left join grade_levels g on g.id = c.grade_level_id and g.school_id = c.school_id
				where c.id = :id and c.school_id = :school""")
			.param("id", classId)
			.param("school", schoolId)
			.query((rs, i) -> new ClassInfo(print(rs.getString("name")), print(rs.getString("grade_name"))))
			.single();
	}

	/**
	 * The name of the school's administrative area of a level (1 region to 3): the chosen area in the document's language, else
	 * English, else the text the school typed for a level the platform has no areas for.
	 */
	private String area(UUID addressId, int level, String language) {
		if (addressId == null || level < 1 || level > 3) {
			return null;
		}
		return this.jdbc.sql("""
				select coalesce(a.name_i18n ->> :language, a.name_i18n ->> 'en',
				                case :level when 1 then d.administrative_level_1 when 2 then d.administrative_level_2
				                            else d.administrative_level_3 end)
				from addresses d
				left join administrative_areas a on a.id = case :level when 1 then d.admin_area_1_id when 2 then d.admin_area_2_id
				                                                else d.admin_area_3_id end
				where d.id = :address""")
			.param("language", language)
			.param("level", level)
			.param("address", addressId)
			.query((rs, i) -> Optional.ofNullable(print(rs.getString(1))))
			.optional()
			.flatMap((name) -> name)
			.orElse(null);
	}

	private String setting(String key, UUID schoolId) {
		return print(this.settings.getString(key, SettingScope.school(schoolId)).orElse(null));
	}

	/** The text as it is printed, or null when empty; 422 when the font cannot show it. */
	private String print(String text) {
		String normalized = DocumentFonts.normalize(text);
		if (normalized == null || normalized.isEmpty()) {
			return null;
		}
		if (!this.fonts.printable(normalized)) {
			throw ApiException.unprocessable("reportcards.unprintable_text");
		}
		return normalized;
	}

}
