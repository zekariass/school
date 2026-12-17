package com.nemaz.school.lessonplans.application;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.calendar.EthiopianCalendar;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.i18n.SupportedLocales;
import com.nemaz.school.common.pdf.DocumentFonts;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanSummary;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ResourceView;
import com.nemaz.school.lessonplans.domain.TemplateField;
import com.nemaz.school.lessonplans.infrastructure.LessonPlanRenderer;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The PDF of a lesson plan, <b>made on demand</b> and stored nowhere (the same pattern as the receipts of the fees module, M31b,
 * on the engine of report cards, M41: {@code common.pdf}). It is not an issued document: a plan changes until it is approved, so
 * a stored file would only be a stale copy that has to be protected on its own.
 * <ul>
 * <li><b>Readers</b> are exactly the readers of the plan: it asks {@link LessonPlanService#get} first (staff of the school, or a
 * holder of {@code school.lesson_plans.read|review}; a plan the caller may not read, and any non-staff caller, is 404), so the
 * two cannot disagree.</li>
 * <li><b>Layout</b> is the plan's own template, in order: the section headings in the requested language (else English, else the
 * first the format has), text as written, ACTIVITIES with their minutes and a total. A sample format prints its notice.</li>
 * <li><b>Nothing the author wrote leaves the plan</b>: the file has no review comments and no names but the author's and the
 * school's; text the font cannot print refuses the print (422) with the section keys, never dropped or replaced.</li>
 * <li><b>Not logged</b>: audit rows carry the plan id, level, revision and language; the text of the plan is in no audit row,
 * event or log.</li>
 * </ul>
 */
@Service
public class LessonPlanPrintService {

	private static final String ETHIOPIAN = "ETHIOPIAN";

	private final LessonPlanService plans;

	private final LessonPlanRenderer renderer;

	private final DocumentFonts fonts;

	private final SupportedLocales locales;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	LessonPlanPrintService(LessonPlanService plans, LessonPlanRenderer renderer, DocumentFonts fonts, SupportedLocales locales,
			RateLimiter limiter, AuditLog audit, JdbcClient jdbc) {
		this.plans = plans;
		this.renderer = renderer;
		this.fonts = fonts;
		this.locales = locales;
		this.limiter = limiter;
		this.audit = audit;
		this.jdbc = jdbc;
	}

	/** The file and the name it is saved under (the plan's id: never a title or a person). */
	public record Printed(byte[] bytes, String fileName) {

		@Override
		public String toString() {
			return "Printed[redacted]";
		}

	}

	private record School(String name, String calendar) {
	}

	/** Text that cannot be printed is collected here and refused at the end, with the names of the places. */
	private final class Problems {

		private final List<String> places = new ArrayList<>();

		/** The text as it is printed, or null when empty. */
		String print(String text, String place) {
			String normalized = DocumentFonts.normalize(text);
			if (normalized == null || normalized.isEmpty()) {
				return null;
			}
			if (!LessonPlanPrintService.this.fonts.printable(normalized) && !this.places.contains(place)) {
				this.places.add(place);
			}
			return normalized;
		}

		void check() {
			if (!this.places.isEmpty()) {
				throw ApiException.unprocessable("lesson_plan.unprintable_text").with("fields", List.copyOf(this.places));
			}
		}

	}

	@Transactional
	public Printed print(CurrentUser user, UUID schoolId, UUID planId, String requestedLanguage) {
		PlanView view = this.plans.get(user, schoolId, planId);
		this.limiter.consume("lesson-plan-print-user", user.userId().toString(), 120, Duration.ofHours(1), "lesson_plan.print_rate_limited",
				RateLimiter.FailureMode.CLOSED);
		String language = this.locales
			.localeOf((requestedLanguage != null) ? requestedLanguage : LocaleContextHolder.getLocale().getLanguage())
			.getLanguage();
		byte[] pdf = this.renderer.render(page(schoolId, view, language));
		this.audit.record(AuditEntry.of("lesson_plan.print", AuditOutcome.SUCCESS)
			.target("lesson_plan", planId)
			.school(schoolId)
			.metadata("level", view.plan().planLevel().name())
			.metadata("revision", view.plan().revision())
			.metadata("language", language));
		return new Printed(pdf, "lesson-plan-" + planId + ".pdf");
	}

	private LessonPlanRenderer.Plan page(UUID schoolId, PlanView view, String language) {
		PlanSummary plan = view.plan();
		School school = this.jdbc.sql("select name, default_calendar_code from schools where id = :id")
			.param("id", schoolId)
			.query((rs, i) -> new School(rs.getString("name"), rs.getString("default_calendar_code")))
			.single();
		Problems problems = new Problems();
		List<LessonPlanRenderer.Fact> facts = new ArrayList<>();
		fact(facts, language, "class", problems.print(plan.className(), "class"));
		fact(facts, language, "subject", problems.print(plan.subjectName(), "subject"));
		fact(facts, language, "teacher", problems.print(plan.ownerName(), "teacher"));
		fact(facts, language, "year", problems.print(name("academic_years", plan.academicYearId()), "year"));
		if (plan.academicPeriodId() != null) {
			fact(facts, language, "term", problems.print(name("academic_periods", plan.academicPeriodId()), "term"));
		}
		if (plan.weekStart() != null) {
			fact(facts, language, "week", date(plan.weekStart(), school.calendar(), language));
		}
		if (plan.planDate() != null) {
			fact(facts, language, "date", date(plan.planDate(), school.calendar(), language));
		}
		fact(facts, language, "status", this.renderer.text(language, "status_value",
				this.renderer.text(language, "status." + plan.status().name()), Integer.toString(plan.revision())));

		List<LessonPlanRenderer.Section> sections = new ArrayList<>();
		for (TemplateField field : view.template().fields()) {
			sections.add(section(field, view.content().get(field.key()), language, problems));
		}
		List<String> resources = new ArrayList<>();
		for (ResourceView resource : view.resources()) {
			String title = problems.print(resource.title(), "resources");
			if (title != null) {
				resources.add(title);
			}
		}
		String format = problems.print(localized(view.template().name(), language), "format");
		String formatLine = this.renderer.text(language, "format") + ": " + this.renderer.text(language, "format_value",
				(format != null) ? format : "", Integer.toString(view.template().templateVersion()));
		String schoolName = problems.print(school.name(), "school");
		String title = problems.print(plan.title(), "title");
		problems.check();
		return new LessonPlanRenderer.Plan(language, plan.planLevel().name(), schoolName, this.renderer.text(language, "title." + plan.planLevel().name()),
				title, formatLine, view.template().sample() ? this.renderer.text(language, "sample") : null, facts, sections, resources);
	}

	private void fact(List<LessonPlanRenderer.Fact> facts, String language, String key, String value) {
		if (value != null) {
			facts.add(new LessonPlanRenderer.Fact(this.renderer.text(language, key), value));
		}
	}

	private LessonPlanRenderer.Section section(TemplateField field, Object value, String language, Problems problems) {
		String heading = problems.print(localized(field.label(), language), field.key());
		if (field.type() == TemplateField.FieldType.ACTIVITIES) {
			List<LessonPlanRenderer.Activity> rows = new ArrayList<>();
			if (value instanceof List<?> list) {
				for (Object item : list) {
					if (item instanceof Map<?, ?> row && row.get("description") instanceof String description) {
						int minutes = (row.get("minutes") instanceof Number number) ? number.intValue() : 0;
						String printed = problems.print(description, field.key());
						rows.add(new LessonPlanRenderer.Activity((printed != null) ? printed : "", minutes));
					}
				}
			}
			return new LessonPlanRenderer.Section((heading != null) ? heading : field.key(), null, rows);
		}
		String text = (value instanceof String string) ? problems.print(string, field.key()) : null;
		return new LessonPlanRenderer.Section((heading != null) ? heading : field.key(), text, List.of());
	}

	/** The text in the language, else English, else the first one the map has (the map is small and its order is the template's). */
	static String localized(Map<String, String> labels, String language) {
		if (labels == null || labels.isEmpty()) {
			return null;
		}
		String text = labels.get(language);
		if (text == null) {
			text = labels.get(SupportedLocales.FALLBACK);
		}
		return (text != null) ? text : labels.values().iterator().next();
	}

	private String name(String table, UUID id) {
		// the two tables are fixed here, never taken from a request
		return this.jdbc.sql("select name from " + table + " where id = :id").param("id", id).query(String.class).optional().orElse(null);
	}

	/** The school-local date as the school's calendar writes it. */
	private String date(LocalDate date, String calendar, String language) {
		if (ETHIOPIAN.equals(calendar)) {
			EthiopianCalendar.Civil civil = EthiopianCalendar.toEthiopian(date);
			return this.renderer.text(language, "date_ec",
					String.format(Locale.ROOT, "%02d/%02d/%d", civil.day(), civil.month(), civil.year()));
		}
		return String.format(Locale.ROOT, "%02d/%02d/%d", date.getDayOfMonth(), date.getMonthValue(), date.getYear());
	}

}
