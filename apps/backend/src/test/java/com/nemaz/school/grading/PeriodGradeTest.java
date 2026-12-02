package com.nemaz.school.grading;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Period grades: computed from the weights (golden cases), excused and absent marks, the school setting, recomputation that starts
 * from the marks, the teacher's override with its reason code, and publication.
 */
@IntegrationTest
class PeriodGradeTest extends GradingTestSupport {

	private JsonNode compute(G g, Persona by) throws Exception {
		return call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", by, map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
	}

	private JsonNode lineOf(JsonNode computed, UUID student) {
		for (JsonNode l : computed.get("periodGrades")) {
			if (student.toString().equals(l.get("studentId").asString())) {
				return l;
			}
		}
		throw new AssertionError("no line for " + student);
	}

	private JsonNode compute(G g) throws Exception {
		return compute(g, g.lead());
	}

	private UUID line(G g, UUID student) throws Exception {
		return UUID.fromString(lineOf(compute(g), student).get("id").asString());
	}

	/** Exam A (40 marks, weight 30) and Exam B (20 marks, weight 70) in term 1 of Maths. */
	private UUID[] twoExams(G g) throws Exception {
		UUID a = assessment(g, g.class1A(), g.maths(), g.period1(), "A", 40, 30.0, g.lead());
		UUID b = assessment(g, g.class1A(), g.maths(), g.period1(), "B", 20, 70.0, g.lead());
		return new UUID[] { a, b };
	}

	@Test
	void theLineIsTheWeightedMeanOfThePercentages() throws Exception {
		G g = g("pg1");
		UUID[] e = twoExams(g);
		enter(g, g.class1A(), e[0], g.lead(), mark(g.a1(), 34), mark(g.a2(), 40)); // 85 %, 100 %
		enter(g, g.class1A(), e[1], g.lead(), mark(g.a1(), 10), mark(g.a2(), 15)); // 50 %, 75 %
		JsonNode out = compute(g);
		assertThat(out.get("countedAssessments").asInt()).isEqualTo(2);
		// (85 * 30 + 50 * 70) / 100 = 60.5 ; (100 * 30 + 75 * 70) / 100 = 82.5
		JsonNode a1 = lineOf(out, g.a1());
		assertThat(dec(a1.get("computedScore"))).isEqualByComparingTo("60.5");
		assertThat(dec(a1.get("score"))).isEqualByComparingTo("60.5");
		assertThat(a1.get("gradeLabel").asString()).isEqualTo("D");
		assertThat(a1.get("status").asString()).isEqualTo("DRAFT");
		assertThat(dec(lineOf(out, g.a2()).get("computedScore"))).isEqualByComparingTo("82.5");
		assertThat(lineOf(out, g.a2()).get("gradeLabel").asString()).isEqualTo("B");
		// the grid carries the lines of the subject and period
		assertThat(get(g.cls(g.class1A()) + "/gradebook?subjectId=" + g.maths() + "&academicPeriodId=" + g.period1(), g.lead()).get("periodGrades")).hasSize(2);
		assertThat(get(g.cls(g.class1A()) + "/period-grades?subjectId=" + g.maths() + "&academicPeriodId=" + g.period1(), g.lead())).hasSize(2);
	}

	@Test
	void recomputingStartsFromTheMarksAndRepeatsGiveTheSameLines() throws Exception {
		G g = g("pg2");
		UUID[] e = twoExams(g);
		enter(g, g.class1A(), e[0], g.lead(), mark(g.a1(), 34));
		enter(g, g.class1A(), e[1], g.lead(), mark(g.a1(), 10));
		BigDecimal first = dec(lineOf(compute(g), g.a1()).get("computedScore"));
		for (int i = 0; i < 3; i++) {
			assertThat(dec(lineOf(compute(g), g.a1()).get("computedScore"))).isEqualByComparingTo(first);
		}
		assertThat(this.jdbc.queryForObject("select count(*) from period_grades where student_id = ? and class_id = ?", Integer.class, g.a1(), g.class1A())).isEqualTo(1);
		// a changed mark changes the line, whatever was computed before (no deltas)
		enter(g, g.class1A(), e[1], g.lead(), markAt(g.a1(), 20, 0));
		// (85 * 30 + 100 * 70) / 100 = 95.5
		assertThat(dec(lineOf(compute(g), g.a1()).get("computedScore"))).isEqualByComparingTo("95.5");
		// an assessment without weight, with weight zero, of another subject or of another period is not counted
		UUID noWeight = assessment(g, g.class1A(), g.maths(), g.period1(), "No weight", 10, null, g.lead());
		UUID zero = assessment(g, g.class1A(), g.maths(), g.period1(), "Zero", 10, 0.0, g.lead());
		UUID english = assessment(g, g.class1A(), g.english(), g.period1(), "English", 10, 50.0, g.lead());
		UUID term2 = assessment(g, g.class1A(), g.maths(), g.period2(), "Term 2", 10, 50.0, g.lead());
		for (UUID other : List.of(noWeight, zero, english, term2)) {
			enter(g, g.class1A(), other, g.lead(), mark(g.a1(), 0));
		}
		JsonNode again = compute(g);
		assertThat(again.get("countedAssessments").asInt()).isEqualTo(2);
		assertThat(dec(lineOf(again, g.a1()).get("computedScore"))).isEqualByComparingTo("95.5");
	}

	@Test
	void excusedIsLeftOutAbsentCountsAsZeroUnlessTheSchoolSaysOtherwise() throws Exception {
		G g = g("pg3");
		UUID[] e = twoExams(g);
		enter(g, g.class1A(), e[0], g.lead(), mark(g.a1(), 34), map("studentId", g.a2(), "absent", true));
		enter(g, g.class1A(), e[1], g.lead(), map("studentId", g.a1(), "excused", true), mark(g.a2(), 20));
		JsonNode out = compute(g);
		// excused in B: only A counts (its weight is the whole)
		assertThat(dec(lineOf(out, g.a1()).get("computedScore"))).isEqualByComparingTo("85");
		// absent in A counts as 0 (the default): (0 * 30 + 100 * 70) / 100 = 70
		assertThat(dec(lineOf(out, g.a2()).get("computedScore"))).isEqualByComparingTo("70");
		setting(g.schoolId(), "grading.absent_counts_as_zero", false);
		// absent left out like an excused one: only B counts
		assertThat(dec(lineOf(compute(g), g.a2()).get("computedScore"))).isEqualByComparingTo("100");
		// a student with nothing counted has no computed score and no label
		UUID empty = assessment(g, g.class1A(), g.science(), g.period1(), "Science", 10, 50.0, g.lead());
		enter(g, g.class1A(), empty, g.lead(), mark(g.a1(), 5));
		JsonNode science = call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.lead(), map("subjectId", g.science(), "academicPeriodId", g.period1()), 200);
		assertThat(nothing(lineOf(science, g.a2()), "computedScore")).isTrue();
		assertThat(nothing(lineOf(science, g.a2()), "gradeLabel")).isTrue();
		assertThat(dec(lineOf(science, g.a1()).get("computedScore"))).isEqualByComparingTo("50");
	}

	@Test
	void theTeachersOverrideKeepsItsReasonSurvivesARecomputeAndCanBeTakenBack() throws Exception {
		G g = g("pg4");
		UUID[] e = twoExams(g);
		enter(g, g.class1A(), e[0], g.lead(), mark(g.a1(), 34));
		enter(g, g.class1A(), e[1], g.lead(), mark(g.a1(), 10));
		UUID line = line(g, g.a1());
		String url = g.cls(g.class1A()) + "/period-grades/" + line;
		JsonNode over = call(HttpMethod.PUT, url + "/override", g.mathsTeacher(), map("finalScore", 72, "reasonCode", "EXTRA_WORK"), 200);
		assertThat(dec(over.get("finalScore"))).isEqualByComparingTo("72");
		assertThat(dec(over.get("computedScore"))).isEqualByComparingTo("60.5");
		assertThat(dec(over.get("score"))).isEqualByComparingTo("72");
		assertThat(over.get("overrideReasonCode").asString()).isEqualTo("EXTRA_WORK");
		assertThat(over.get("gradeLabel").asString()).isEqualTo("C");
		// a recomputation keeps it and updates the computed score and nothing else
		enter(g, g.class1A(), e[1], g.lead(), markAt(g.a1(), 20, 0));
		JsonNode again = lineOf(compute(g), g.a1());
		assertThat(dec(again.get("finalScore"))).isEqualByComparingTo("72");
		assertThat(dec(again.get("computedScore"))).isEqualByComparingTo("95.5");
		assertThat(again.get("gradeLabel").asString()).isEqualTo("C");
		// refused: no reason, out of range, a stale version
		assertThat(statusOf(HttpMethod.PUT, url + "/override", g.lead(), map("finalScore", 72))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.PUT, url + "/override", g.lead(), map("finalScore", 101, "reasonCode", "OTHER"))).isEqualTo(400);
		assertThat(failure(HttpMethod.PUT, url + "/override", g.lead(), map("finalScore", 80, "reasonCode", "OTHER", "expectedVersion", 0), 409)).isEqualTo("grading.result_changed");
		// the audit entry has the reason code and no score
		String meta = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'grading.period.override' and target_id = ?", String.class, line);
		assertThat(this.json.readTree(meta).propertyNames()).containsExactlyInAnyOrder("classId", "reason");
		assertThat(meta).contains("EXTRA_WORK");
		// comment and clearing
		JsonNode commented = call(HttpMethod.PUT, url + "/comment", g.lead(), map("teacherComment", "  Steady progress "), 200);
		assertThat(commented.get("teacherComment").asString()).isEqualTo("Steady progress");
		JsonNode cleared = call(HttpMethod.DELETE, url + "/override", g.lead(), null, 200);
		assertThat(nothing(cleared, "finalScore")).isTrue();
		assertThat(nothing(cleared, "overrideReasonCode")).isTrue();
		assertThat(dec(cleared.get("score"))).isEqualByComparingTo("95.5");
		assertThat(cleared.get("gradeLabel").asString()).isEqualTo("A");
	}

	@Test
	void publishingNeedsEveryWeightedAssessmentPublishedAndFreezesTheLines() throws Exception {
		G g = g("pg5");
		UUID[] e = twoExams(g);
		enter(g, g.class1A(), e[0], g.lead(), mark(g.a1(), 34), mark(g.a2(), 40));
		enter(g, g.class1A(), e[1], g.lead(), mark(g.a1(), 10), mark(g.a2(), 15));
		String publish = g.cls(g.class1A()) + "/period-grades/publish";
		Object group = map("subjectId", g.maths(), "academicPeriodId", g.period1());
		assertThat(failure(HttpMethod.POST, publish, g.lead(), group, 409)).isEqualTo("grading.period_has_unpublished");
		publishAssessment(g, g.class1A(), e[0], g.lead());
		assertThat(failure(HttpMethod.POST, publish, g.lead(), group, 409)).isEqualTo("grading.period_has_unpublished");
		publishAssessment(g, g.class1A(), e[1], g.lead());
		UUID line = line(g, g.a1());
		call(HttpMethod.PUT, g.cls(g.class1A()) + "/period-grades/" + line + "/override", g.lead(), map("finalScore", 70, "reasonCode", "MODERATION"), 200);
		call(HttpMethod.PUT, g.cls(g.class1A()) + "/period-grades/" + line + "/comment", g.lead(), map("teacherComment", "Good term"), 200);
		JsonNode out = call(HttpMethod.POST, publish, g.lead(), group, 200);
		assertThat(lineOf(out, g.a1()).get("status").asString()).isEqualTo("PUBLISHED");
		// the family reads the score that counts, its label and the comment, never why it is what it is
		JsonNode mine = get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1());
		assertThat(mine).hasSize(1);
		assertThat(dec(mine.get(0).get("score"))).isEqualByComparingTo("70");
		assertThat(mine.get(0).get("gradeLabel").asString()).isEqualTo("C");
		assertThat(mine.get(0).get("teacherComment").asString()).isEqualTo("Good term");
		assertThat(mine.get(0).get("periodName").asString()).isEqualTo("Term 1");
		assertThat(mine.get(0).propertyNames()).doesNotContain("overrideReasonCode", "computedScore", "finalScore");
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a2(), g.studentA2())).hasSize(1);
		assertThat(failure(HttpMethod.GET, g.grading() + "/period-grades?studentId=" + g.a2(), g.gA1(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1() + "&academicPeriodId=" + g.period2(), g.gA1())).isEmpty();
		// a published line is frozen: compute, override, comment, publish again
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.lead(), group, 409)).isEqualTo("grading.period_grades_published");
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/period-grades/" + line + "/override", g.lead(), map("finalScore", 99, "reasonCode", "OTHER"), 409))
			.isEqualTo("grading.period_grades_published");
		assertThat(failure(HttpMethod.POST, publish, g.lead(), group, 409)).isEqualTo("grading.period_grades_published");
		// only a manager takes them back, with a reason code
		String unpublish = g.cls(g.class1A()) + "/period-grades/unpublish";
		assertThat(failure(HttpMethod.POST, unpublish, g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1(), "reasonCode", "OTHER"), 403))
			.isEqualTo("grading.not_allowed");
		call(HttpMethod.POST, unpublish, g.admin(), map("subjectId", g.maths(), "academicPeriodId", g.period1(), "reasonCode", "CORRECTION"), 200);
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1())).isEmpty();
		assertThat(failure(HttpMethod.POST, unpublish, g.admin(), map("subjectId", g.maths(), "academicPeriodId", g.period1(), "reasonCode", "CORRECTION"), 409))
			.isEqualTo("grading.period_not_published");
	}

	@Test
	void periodGradesFollowTheSubjectLimitsAndTheGroupIsChecked() throws Exception {
		G g = g("pg6");
		UUID[] e = twoExams(g);
		enter(g, g.class1A(), e[0], g.lead(), mark(g.a1(), 34));
		String compute = g.cls(g.class1A()) + "/period-grades/compute";
		Object maths = map("subjectId", g.maths(), "academicPeriodId", g.period1());
		UUID line = line(g, g.a1());
		assertThat(failure(HttpMethod.POST, compute, g.englishTeacher(), maths, 403)).isEqualTo("grading.subject_not_allowed");
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/period-grades/" + line + "/override", g.englishTeacher(), map("finalScore", 50, "reasonCode", "OTHER"), 404))
			.isEqualTo("grading.period_grade_not_found");
		assertThat(failure(HttpMethod.GET, g.cls(g.class1A()) + "/period-grades?subjectId=" + g.maths() + "&academicPeriodId=" + g.period1(), g.englishTeacher(), null, 403))
			.isEqualTo("grading.subject_not_allowed");
		call(HttpMethod.POST, compute, g.mathsTeacher(), maths, 200);
		assertThat(failure(HttpMethod.POST, compute, g.assistant(), maths, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.POST, compute, g.teacherB(), maths, 404)).isEqualTo("class.not_found");
		assertThat(failure(HttpMethod.POST, compute, g.studentA1(), maths, 403)).isEqualTo("grading.not_allowed");
		assertThat(statusOf(HttpMethod.POST, compute, g.gA1(), maths)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, compute, g.otherAdmin(), maths)).isEqualTo(404);
		// a period of another year, a subject the class does not have
		assertThat(failure(HttpMethod.POST, compute, g.lead(), map("subjectId", g.maths(), "academicPeriodId", UUID.randomUUID()), 400)).isEqualTo("grading.period_invalid");
		assertThat(failure(HttpMethod.POST, compute, g.lead(), map("subjectId", UUID.randomUUID(), "academicPeriodId", g.period1()), 400)).isEqualTo("grading.subject_invalid");
		assertThat(statusOf(HttpMethod.POST, compute, g.lead(), map("subjectId", g.maths()))).isEqualTo(400);
		// a line of another class is not found through this one
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1B()) + "/period-grades/" + line + "/override", g.teacherB(), map("finalScore", 50, "reasonCode", "OTHER"), 404))
			.isEqualTo("grading.period_grade_not_found");
	}

}
