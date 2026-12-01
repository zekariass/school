package com.nemaz.school.analytics;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The two read endpoints (M14a): weekly figures and derived rates from a school's own rows, the 26-week limit, and that an
 * answer holds nothing but metric names, codes, dates and numbers. Who may call them is in {@code AuthorizationMatrixTest}.
 */
@IntegrationTest
class AnalyticsApiTest extends AnalyticsTestBase {

	private static final String PLATFORM = "/api/v1/platform/analytics/release-gates";

	private static final Pattern UUID_SHAPE = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

	/** The only field names an answer may contain. */
	private static final Set<String> FIELDS = Set.of("from", "to", "weeks", "weekStart", "weekEnd", "schoolsReporting", "metrics", "rates",
			"metric", "dimension", "count", "sum", "rate", "type", "numerator", "denominator", "value");

	private UUID populatedSchool() {
		UUID school = school("analytics-api");
		UUID teacher = this.personas.newTeacher(school, "analytics-api-teacher");
		UUID student = this.personas.newStudent(school, "analytics-api-student");
		classCreatedAt(school, "a", at(D, 9, 0));
		classCreatedAt(school, "b", at(D, 10, 0));
		classCreatedAt(school, "c", at(D.plusDays(1), 10, 0));
		importJob(school, "STUDENTS", "COMPLETED", at(D, 10, 0));
		importJob(school, "STAFF", "FAILED", at(D, 11, 0));
		guardianLink(school, at(D, 9, 0), at(D.plusDays(1), 9, 0));
		announcement(school, at(D, 9, 0));
		roll(school, teacher, D);
		syncOperation(school, "ATTENDANCE_MARK", "APPLIED", at(D, 9, 0));
		syncOperation(school, "ATTENDANCE_MARK", "APPLIED", at(D, 9, 1));
		syncOperation(school, "POINT_AWARD", "DUPLICATE", at(D, 9, 2));
		syncOperation(school, "POINT_AWARD", "REJECTED", at(D, 9, 3));
		syncOperation(school, "ATTENDANCE_MARK", "CONFLICT", at(D, 9, 4));
		report(school, D, at(D, 10, 0));
		portfolioItem(school, student, at(D, 9, 0));
		post(school, teacher, "TEACHER", at(D.plusDays(8), 9, 0));
		compute(school, D, D.plusDays(10));
		return school;
	}

	private JsonNode fetch(String url, Persona who) throws Exception {
		return this.json.readTree(this.mvc.perform(get(url).with(who.bearer())).andExpect(status().isOk()).andReturn().getResponse()
			.getContentAsString());
	}

	private static JsonNode figure(JsonNode week, String metric, String dimension) {
		for (JsonNode f : week.get("metrics")) {
			if (f.get("metric").asString().equals(metric) && (dimension == null ? f.get("dimension") == null || f.get("dimension").isNull()
					: dimension.equals(f.path("dimension").asString(null)))) {
				return f;
			}
		}
		return null;
	}

	private static JsonNode rate(JsonNode week, String name) {
		for (JsonNode r : week.get("rates")) {
			if (r.get("rate").asString().equals(name)) {
				return r;
			}
		}
		throw new AssertionError("no rate " + name);
	}

	private static void collectFields(JsonNode node, Set<String> into) {
		if (node.isObject()) {
			node.properties().forEach((e) -> {
				into.add(e.getKey());
				collectFields(e.getValue(), into);
			});
		}
		else if (node.isArray()) {
			node.forEach((n) -> collectFields(n, into));
		}
	}

	@Test
	void theSchoolReportHoldsWeeklyCountsAndDerivedRates() throws Exception {
		UUID school = populatedSchool();
		JsonNode report = fetch(PLATFORM + "?schoolId=" + school + "&from=2026-06-08&to=2026-06-21", this.personas.platformAdmin());

		assertThat(report.get("from").asString()).isEqualTo("2026-06-08");
		assertThat(report.get("to").asString()).isEqualTo("2026-06-21");
		assertThat(report.get("weeks")).hasSize(2);
		JsonNode week1 = report.get("weeks").get(0);
		JsonNode week2 = report.get("weeks").get(1);
		assertThat(week1.get("weekStart").asString()).isEqualTo("2026-06-08");
		assertThat(week1.get("weekEnd").asString()).isEqualTo("2026-06-14");
		assertThat(week1.get("schoolsReporting").asLong()).isEqualTo(1);

		// counters are summed over the week, with the dimension codes kept apart
		assertThat(figure(week1, "classes.created", null).get("count").asLong()).isEqualTo(3);
		assertThat(figure(week1, "import.completed", "STUDENTS").get("count").asLong()).isEqualTo(1);
		assertThat(figure(week1, "attendance.completion_seconds", null).get("sum").asLong()).isEqualTo(60);
		assertThat(figure(week2, "classes.created", null)).isNull();

		// the rates
		assertThat(rate(week1, "import.success_rate").get("value").asDouble()).isEqualTo(0.5);
		assertThat(rate(week1, "guardian.link.completion_rate").get("value").asDouble()).isEqualTo(1.0);
		assertThat(rate(week1, "announcement.delivery_rate").get("value").asDouble()).isEqualTo(0.6667);
		assertThat(rate(week1, "announcement.guardian_read_rate").get("value").asDouble()).isEqualTo(0.5);
		assertThat(rate(week1, "attendance.mean_completion_seconds").get("value").asDouble()).isEqualTo(60.0);
		assertThat(rate(week1, "sync.success_rate").get("value").asDouble()).isEqualTo(0.6);
		assertThat(rate(week1, "report.mean_first_response_seconds").get("value").asDouble()).isEqualTo(7200.0);
		// no denominator in the week: no value (the enrolment snapshot is stored for the newest day only)
		assertThat(rate(week1, "teachers.weekly_active_rate").path("value").isNumber()).isFalse();
		assertThat(rate(week1, "teachers.weekly_active_rate").get("denominator").asLong()).isZero();

		// gauges take the last day of the week (D+10 is in week two: the teacher wrote on D+8, the student's item is older than seven days)
		assertThat(rate(week2, "teachers.weekly_active_rate").get("value").asDouble()).isEqualTo(1.0);
		assertThat(rate(week2, "portfolio.participation_rate").get("value").asDouble()).isEqualTo(0.0);
	}

	@Test
	void theAnswerHoldsOnlyMetricNamesCodesDatesAndNumbers() throws Exception {
		UUID school = populatedSchool();
		String body = this.mvc.perform(get(PLATFORM + "?schoolId=" + school + "&from=2026-06-08&to=2026-06-21").with(this.personas.platformAdmin().bearer()))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat(UUID_SHAPE.matcher(body).find()).as("no id in the answer").isFalse();
		assertThat(body).doesNotContain(MARKER).doesNotContain("@");
		Set<String> fields = new HashSet<>();
		collectFields(this.json.readTree(body), fields);
		assertThat(fields).isNotEmpty().isSubsetOf(FIELDS);
	}

	@Test
	void theWholePlatformSumsSchoolsAndCountsThemOnce() throws Exception {
		UUID first = populatedSchool();
		populatedSchool();
		JsonNode all = fetch(PLATFORM + "?from=2026-06-08&to=2026-06-14", this.personas.platformAdmin());
		JsonNode one = fetch(PLATFORM + "?schoolId=" + first + "&from=2026-06-08&to=2026-06-14", this.personas.platformAdmin());
		JsonNode week = all.get("weeks").get(0);
		// the shared test database holds other tests' schools too: at least these two report, and the total is at least both
		assertThat(week.get("schoolsReporting").asLong()).isGreaterThanOrEqualTo(2);
		assertThat(figure(week, "classes.created", null).get("count").asLong())
			.isGreaterThanOrEqualTo(2 * figure(one.get("weeks").get(0), "classes.created", null).get("count").asLong());
	}

	@Test
	void theDefaultRangeIsTheLastEightWeeks() throws Exception {
		JsonNode report = fetch(PLATFORM, this.personas.platformAdmin());
		assertThat(report.get("weeks")).hasSize(8);
		LocalDate lastSunday = LocalDate.parse(report.get("to").asString());
		assertThat(lastSunday.getDayOfWeek()).isEqualTo(java.time.DayOfWeek.SUNDAY);
	}

	@Test
	void rangesAreLimitedToTwentySixWeeks() throws Exception {
		Persona admin = this.personas.platformAdmin();
		this.mvc.perform(get(PLATFORM + "?from=2026-01-05&to=2026-07-05").with(admin.bearer())).andExpect(status().isOk())
			.andExpect(jsonPath("$.weeks.length()").value(26));
		this.mvc.perform(get(PLATFORM + "?from=2026-01-04&to=2026-07-05").with(admin.bearer())).andExpect(status().isUnprocessableContent());
		this.mvc.perform(get(PLATFORM + "?from=2026-06-21&to=2026-06-01").with(admin.bearer())).andExpect(status().isUnprocessableContent());
		this.mvc.perform(get(PLATFORM + "?schoolId=" + UUID.randomUUID()).with(admin.bearer())).andExpect(status().isNotFound());
	}

	@Test
	void aSchoolAdministratorReadsTheirOwnSchoolOnly() throws Exception {
		UUID school = populatedSchool();
		UUID other = school("analytics-api-other");
		Persona admin = this.personas.schoolAdmin(school, "analytics-api-admin");
		JsonNode summary = fetch("/api/v1/schools/" + school + "/analytics/summary?from=2026-06-08&to=2026-06-14", admin);
		assertThat(figure(summary.get("weeks").get(0), "classes.created", null).get("count").asLong()).isEqualTo(3);
		this.mvc.perform(get("/api/v1/schools/" + other + "/analytics/summary").with(admin.bearer())).andExpect(status().isNotFound());
	}

}
