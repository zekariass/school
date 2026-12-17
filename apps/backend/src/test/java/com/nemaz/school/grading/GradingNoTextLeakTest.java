package com.nemaz.school.grading;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.grading.application.GradingModels.ResultEntry;
import com.nemaz.school.grading.application.GradingModels.ResultView;
import com.nemaz.school.grading.application.GradingModels.ResultsRequest;
import com.nemaz.school.grading.application.GradingModels.RubricScoreEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Children's data rule: a mark, a feedback, a rubric comment and a teacher's comment exist in the grading tables and in the
 * responses to the people allowed to read them, and nowhere else: not in the audit log, the stored events, the notifications or
 * the application log, whatever happened (written, refused, published, taken back, overridden).
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class GradingNoTextLeakTest extends GradingTestSupport {

	private static final List<String> CANARIES = List.of("CANARY-FEEDBACK", "CANARY-RUBRIC", "CANARY-COMMENT", "CANARY-TITLE", "CANARY-RUBRIC-TITLE",
			"37.77", "71.31", "999.99");

	/**
	 * A text canary must not appear anywhere; a numeric one (a mark) must not appear as a value. A plain substring search is not
	 * enough for numbers: the text holds timestamps, and "37.77" is inside "...:37.771Z" (a fraction of a second is always three,
	 * six or nine digits, so a value is never followed by another digit), which made the test fail at random.
	 */
	private static void assertNotLeaked(String text, String canary, String where) {
		if (Character.isDigit(canary.charAt(0))) {
			java.util.regex.Pattern value = java.util.regex.Pattern.compile("(?<![0-9])" + java.util.regex.Pattern.quote(canary) + "(?![0-9])");
			assertThat(value.matcher(text).find()).as(where + " contain " + canary).isFalse();
		}
		else {
			assertThat(text).as(where + " contain " + canary).doesNotContain(canary);
		}
	}

	@Test
	void marksAndCommentsAreNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		G g = g("leak");
		JsonNode rubric = call(HttpMethod.POST, g.grading() + "/rubrics", g.lead(), map("title", "CANARY-RUBRIC-TITLE", "criteria", List.of(
				map("title", "CANARY-RUBRIC criterion", "levels", List.of(map("label", "Low", "points", 0), map("label", "High", "points", 5))))), 201);
		UUID criterion = UUID.fromString(rubric.get("criteria").get(0).get("id").asString());
		UUID high = UUID.fromString(rubric.get("criteria").get(0).get("levels").get(1).get("id").asString());
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "CANARY-TITLE exam", 100, 60.0, g.lead());
		UUID project = id(call(HttpMethod.POST, g.assessments(), g.lead(),
				map("assessmentType", "PROJECT", "title", "CANARY-TITLE project", "subjectId", g.maths(), "academicPeriodId", g.period1(), "weight", 40, "rubricId", id(rubric)), 201));
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a1(), "score", 37.77, "feedback", "CANARY-FEEDBACK one"), map("studentId", g.a2(), "absent", true));
		// refused entries are not echoed anywhere either
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a2(), "score", 999.99, "feedback", "CANARY-FEEDBACK refused", "expectedVersion", 0));
		call(HttpMethod.PUT, g.assessments() + "/" + exam + "/results", g.lead(), map("entries", List.of(mark(g.a1(), 1), mark(g.a1(), 2))), 400);
		enter(g, g.class1A(), project, g.lead(), map("studentId", g.a1(), "rubricScores", List.of(map("criterionId", criterion, "levelId", high, "comment", "CANARY-RUBRIC comment"))));
		publishAssessment(g, g.class1A(), exam, g.lead());
		publishAssessment(g, g.class1A(), project, g.lead());
		JsonNode computed = call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		UUID line = null;
		for (JsonNode l : computed.get("periodGrades")) {
			if (g.a1().toString().equals(l.get("studentId").asString())) {
				line = UUID.fromString(l.get("id").asString());
			}
		}
		String period = g.cls(g.class1A()) + "/period-grades/" + line;
		call(HttpMethod.PUT, period + "/override", g.lead(), map("finalScore", 71.31, "reasonCode", "CORRECTION"), 200);
		call(HttpMethod.PUT, period + "/comment", g.lead(), map("teacherComment", "CANARY-COMMENT term"), 200);
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		call(HttpMethod.POST, g.assessments() + "/" + exam + "/unpublish", g.admin(), map("reasonCode", "CORRECTION"), 200);
		publishAssessment(g, g.class1A(), exam, g.lead());
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		// the families read it all, and so the notifications went out
		assertThat(get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items")).isNotEmpty();
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1())).isNotEmpty();
		awaitInbox(g.gA1().userId(), 5);
		settle(g.schoolId());

		// sanity: the canaries do exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from assessment_results where feedback like '%CANARY-FEEDBACK%'", Integer.class)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from assessment_result_rubric_scores where comment like '%CANARY-RUBRIC%'", Integer.class)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from period_grades where teacher_comment like '%CANARY-COMMENT%'", Integer.class)).isEqualTo(1);

		List<String> audit = this.jdbc.queryForList("select action || ' ' || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, g.schoolId());
		assertThat(audit).isNotEmpty();
		String auditText = String.join("\n", audit);
		for (String canary : CANARIES) {
			assertNotLeaked(auditText, canary, "audit");
		}
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'grading.%'", Integer.class, g.schoolId())).isGreaterThan(10);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication where event_type like 'com.nemaz.school.grading.%'", String.class);
		assertThat(events).isNotEmpty();
		String eventText = String.join("\n", events);
		for (String canary : CANARIES) {
			assertNotLeaked(eventText, canary, "events");
		}
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, g.schoolId());
		assertThat(notes).isNotEmpty();
		String noteText = String.join("\n", notes);
		for (String canary : CANARIES) {
			assertNotLeaked(noteText, canary, "notifications");
		}
		for (String canary : CANARIES) {
			assertNotLeaked(output.getAll(), canary, "log");
		}
	}

	@Test
	void theRequestAndViewRecordsDoNotPrintTheirContent() {
		UUID id = UUID.randomUUID();
		ResultEntry entry = new ResultEntry(id, new BigDecimal("37.77"), false, false, "CANARY-FEEDBACK", List.of(new RubricScoreEntry(id, id, "CANARY-RUBRIC")), 3);
		assertThat(entry.toString()).doesNotContain("37.77").doesNotContain("CANARY");
		assertThat(new ResultsRequest(List.of(entry)).toString()).doesNotContain("37.77").doesNotContain("CANARY");
		ResultView view = new ResultView(id, id, new BigDecimal("37.77"), "A", false, false, "CANARY-FEEDBACK", com.nemaz.school.grading.application.GradingModels.GradeStatus.DRAFT,
				null, 0, List.of());
		assertThat(view.toString()).doesNotContain("37.77").doesNotContain("CANARY");
	}

}
