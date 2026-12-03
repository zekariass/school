package com.nemaz.school.grading;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Assessment plans: weights, activation, drop-lowest, the lock at the first result and the reasons a change then needs, who may touch a
 * plan, the plan's computation of the period grades and the rule that a plan's assessments are published with its marklist.
 */
@IntegrationTest
class AssessmentPlanTest extends MarklistTestSupport {

	@Test
	void weightsMustAddUpToOneHundredToActivateAndThenStayThere() throws Exception {
		G g = g("plan-weights");
		JsonNode plan = createPlan(g, g.class1A(), g.maths(), g.period1(), g.mathsTeacher(), 201, comp("Quizzes", "QUIZ", 30, 10, 0), comp("Exam", "FINAL", 30, 50, 0));
		UUID id = id(plan);
		assertThat(plan.get("status").asString()).isEqualTo("DRAFT");
		assertThat(dec(plan.get("weightTotal"))).isEqualByComparingTo("60");
		assertThat(failure(HttpMethod.POST, plans(g, g.class1A()) + "/" + id + "/activate", g.mathsTeacher(), null, 409)).isEqualTo("grading.weights_must_total_100");
		// a draft is free: replace the components (the first one is kept by its id)
		UUID quizzes = componentOf(plan, 0);
		JsonNode updated = call(HttpMethod.PUT, plans(g, g.class1A()) + "/" + id, g.mathsTeacher(), map("components",
				List.of(map("id", quizzes, "name", "Quizzes", "componentType", "QUIZ", "weightPct", 40, "maxScore", 10, "dropLowestN", 1), comp("Exam", "FINAL", 60, 50, 0))), 200);
		assertThat(dec(updated.get("weightTotal"))).isEqualByComparingTo("100");
		assertThat(componentOf(updated, 0)).isEqualTo(quizzes);
		assertThat(call(HttpMethod.POST, plans(g, g.class1A()) + "/" + id + "/activate", g.mathsTeacher(), null, 200).get("status").asString()).isEqualTo("ACTIVE");
		// an active plan can never be saved with other weights
		assertThat(failure(HttpMethod.PUT, plans(g, g.class1A()) + "/" + id, g.mathsTeacher(),
				map("components", List.of(comp("Only", "FINAL", 90, 50, 0))), 409)).isEqualTo("grading.weights_must_total_100");
		assertThat(failure(HttpMethod.POST, plans(g, g.class1A()) + "/" + id + "/activate", g.mathsTeacher(), null, 409)).isEqualTo("grading.plan_already_active");
		// one plan per class, subject and period
		assertThat(failure(HttpMethod.POST, plans(g, g.class1A()), g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1(), "components",
				List.of(comp("X", "FINAL", 100, 10, 0))), 409)).isEqualTo("grading.plan_exists");
		// validation: a weight above 100, no components, a subject that is not the class's, a scheme of another school
		assertThat(statusOf(HttpMethod.POST, plans(g, g.class1A()), g.lead(), map("subjectId", g.english(), "academicPeriodId", g.period1(), "components",
				List.of(comp("X", "FINAL", 101, 10, 0))))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, plans(g, g.class1A()), g.lead(), map("subjectId", g.english(), "academicPeriodId", g.period1(), "components", List.of()))).isEqualTo(400);
		assertThat(failure(HttpMethod.POST, plans(g, g.class1A()), g.lead(), map("subjectId", UUID.randomUUID(), "academicPeriodId", g.period1(), "components",
				List.of(comp("X", "FINAL", 100, 10, 0))), 400)).isEqualTo("grading.subject_invalid");
	}

	@Test
	void whoMayTouchAPlan() throws Exception {
		G g = g("plan-who");
		UUID id = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		String url = plans(g, g.class1A()) + "/" + id;
		// readers: the lead, the co-teacher, the Maths teacher, the administrator
		for (var reader : List.of(g.lead(), g.co(), g.mathsTeacher(), g.admin())) {
			assertThat(statusOf(HttpMethod.GET, url, reader, null)).isEqualTo(200);
		}
		// the English teacher does not know a Maths plan exists; the assistant, students and guardians have no access to marks at all
		assertThat(statusOf(HttpMethod.GET, url, g.englishTeacher(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, url, g.assistant(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, url, g.studentA1(), null)).isEqualTo(403);
		for (var denied : List.of(g.gA1(), g.gRestricted(), g.outsider(), g.otherAdmin(), g.teacherB())) {
			assertThat(statusOf(HttpMethod.GET, url, denied, null)).isIn(403, 404);
		}
		assertThat(statusOf(HttpMethod.GET, plans(g, g.class1A()), g.studentA1(), null)).isEqualTo(403);
		// a reader of the subject may not write it; the English teacher may not create a plan for Maths
		assertThat(statusOf(HttpMethod.POST, plans(g, g.class1A()), g.englishTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period2(), "components",
				List.of(comp("X", "FINAL", 100, 10, 0))))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, plans(g, g.class1A()), g.assistant(), map("subjectId", g.maths(), "academicPeriodId", g.period2(), "components",
				List.of(comp("X", "FINAL", 100, 10, 0))))).isEqualTo(403);
		// a subject teacher lists only the plans of their subject
		activePlan(g, g.class1A(), g.english(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		assertThat(get(plans(g, g.class1A()), g.mathsTeacher())).hasSize(1);
		assertThat(get(plans(g, g.class1A()), g.lead())).hasSize(2);
		// another class's plan is not found in this class
		assertThat(statusOf(HttpMethod.GET, plans(g, g.class1B()) + "/" + id, g.teacherB(), null)).isEqualTo(404);
	}

	@Test
	void theFirstResultLocksThePlanAndAChangeThenNeedsAReasonAndRecomputes() throws Exception {
		G g = g("plan-lock");
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Quizzes", "QUIZ", 30, 10, 1), comp("Exam", "FINAL", 70, 50, 0));
		JsonNode view = plan(g, g.class1A(), plan, g.lead());
		UUID quizzes = componentOf(view, 0);
		UUID exam = componentOf(view, 1);
		UUID q1 = linked(g, g.class1A(), g.maths(), g.period1(), quizzes, "Quiz 1", 10, g.lead());
		UUID q2 = linked(g, g.class1A(), g.maths(), g.period1(), quizzes, "Quiz 2", 10, g.lead());
		UUID q3 = linked(g, g.class1A(), g.maths(), g.period1(), quizzes, "Quiz 3", 10, g.lead());
		UUID fin = linked(g, g.class1A(), g.maths(), g.period1(), exam, "Final", 50, g.lead());
		assertThat(plan(g, g.class1A(), plan, g.lead()).get("status").asString()).isEqualTo("ACTIVE");
		enter(g, g.class1A(), q1, g.lead(), mark(g.a1(), 10));
		assertThat(plan(g, g.class1A(), plan, g.lead()).get("status").asString()).isEqualTo("LOCKED");
		assertThat(plan(g, g.class1A(), plan, g.lead()).get("lockedAt")).isNotNull();
		enter(g, g.class1A(), q2, g.lead(), mark(g.a1(), 2));
		enter(g, g.class1A(), q3, g.lead(), mark(g.a1(), 8));
		enter(g, g.class1A(), fin, g.lead(), mark(g.a1(), 40));
		// drop-lowest: quizzes (100, 20, 80) keep 100 and 80 = 90; final 80; (90 * 30 + 80 * 70) / 100 = 83
		JsonNode computed = call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		JsonNode line = null;
		for (JsonNode l : computed.get("periodGrades")) {
			if (g.a1().toString().equals(l.get("studentId").asString())) {
				line = l;
			}
		}
		assertThat(dec(line.get("computedScore"))).isEqualByComparingTo("83");
		assertThat(computed.get("countedAssessments").asInt()).isEqualTo(4);
		// a change of a locked plan needs a reason ...
		List<java.util.Map<String, Object>> halves = List.of(
				map("id", quizzes, "name", "Quizzes", "componentType", "QUIZ", "weightPct", 50, "maxScore", 10, "dropLowestN", 1),
				map("id", exam, "name", "Final", "componentType", "FINAL", "weightPct", 50, "maxScore", 50, "dropLowestN", 0));
		assertThat(failure(HttpMethod.PUT, plans(g, g.class1A()) + "/" + plan, g.lead(), map("components", halves), 400)).isEqualTo("grading.reason_required");
		// ... and recomputes the lines from the marks: (90 * 50 + 80 * 50) / 100 = 85
		call(HttpMethod.PUT, plans(g, g.class1A()) + "/" + plan, g.lead(), map("components", halves, "reasonCode", "CORRECTION"), 200);
		// the student's own line (the order of the lines is not what this test is about: another student has no marks)
		JsonNode lines = get(g.cls(g.class1A()) + "/period-grades?subjectId=" + g.maths() + "&academicPeriodId=" + g.period1(), g.lead());
		JsonNode recomputed = null;
		for (JsonNode l : lines) {
			if (g.a1().toString().equals(l.get("studentId").asString())) {
				recomputed = l;
			}
		}
		assertThat(recomputed).isNotNull();
		assertThat(dec(recomputed.get("computedScore"))).isEqualByComparingTo("85");
		// a locked plan cannot be deleted; a component with assessments cannot go
		assertThat(failure(HttpMethod.DELETE, plans(g, g.class1A()) + "/" + plan, g.lead(), null, 409)).isEqualTo("grading.plan_locked");
		assertThat(failure(HttpMethod.PUT, plans(g, g.class1A()) + "/" + plan, g.lead(),
				map("components", List.of(map("id", exam, "name", "Final", "componentType", "FINAL", "weightPct", 100, "maxScore", 50, "dropLowestN", 0)), "reasonCode", "OTHER"),
				409)).isEqualTo("grading.component_in_use");
		// moving an assessment of a locked plan needs a reason too
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + q1 + "/component", g.lead(), map("componentId", exam), 400)).isEqualTo("grading.reason_required");
		link(g, g.class1A(), q1, exam, "CORRECTION", g.lead(), 200);
	}

	@Test
	void anAssessmentJoinsOnlyAnActivePlanOfItsOwnSubjectAndPeriod() throws Exception {
		G g = g("plan-link");
		UUID draft = id(createPlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), 201, comp("Exam", "FINAL", 100, 100, 0)));
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Exam", 100, null, g.lead());
		UUID component = componentOf(plan(g, g.class1A(), draft, g.lead()), 0);
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + exam + "/component", g.lead(), map("componentId", component), 409)).isEqualTo("grading.plan_not_active");
		call(HttpMethod.POST, plans(g, g.class1A()) + "/" + draft + "/activate", g.lead(), null, 200);
		// the English teacher cannot move a Maths assessment (it is not theirs to read)
		assertThat(statusOf(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + exam + "/component", g.englishTeacher(), map("componentId", component))).isEqualTo(404);
		// an assessment of another period, or of no subject, is not plannable
		UUID other = assessment(g, g.class1A(), g.maths(), g.period2(), "Term 2", 10, null, g.lead());
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + other + "/component", g.lead(), map("componentId", component), 409)).isEqualTo("grading.plan_not_active");
		UUID noSubject = assessment(g, g.class1A(), null, g.period1(), "General", 10, null, g.lead());
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + noSubject + "/component", g.lead(), map("componentId", component), 400)).isEqualTo("grading.assessment_not_plannable");
		// a component that is not the plan's
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + exam + "/component", g.lead(), map("componentId", UUID.randomUUID()), 400)).isEqualTo("grading.component_invalid");
		JsonNode joined = link(g, g.class1A(), exam, component, g.lead(), 200);
		assertThat(joined.get("assessmentPlanComponentId").asString()).isEqualTo(component.toString());
		// the period of an assessment of a plan cannot change; taking it out of an ACTIVE plan needs no reason
		assertThat(failure(HttpMethod.PATCH, g.cls(g.class1A()) + "/assessments/" + exam, g.lead(), map("academicPeriodId", g.period2()), 409)).isEqualTo("grading.assessment_in_plan");
		assertThat(link(g, g.class1A(), exam, null, g.lead(), 200).get("assessmentPlanComponentId")).isNull();
		// a plan with an assessment cannot be deleted, an empty one can
		link(g, g.class1A(), exam, component, g.lead(), 200);
		assertThat(failure(HttpMethod.DELETE, plans(g, g.class1A()) + "/" + draft, g.lead(), null, 409)).isEqualTo("grading.plan_in_use");
		link(g, g.class1A(), exam, null, g.lead(), 200);
		call(HttpMethod.DELETE, plans(g, g.class1A()) + "/" + draft, g.lead(), null, 204);
	}

	@Test
	void anAssessmentOfAPlanIsPublishedOnlyWithItsMarklist() throws Exception {
		G g = g("plan-publish");
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		UUID exam = linked(g, g.class1A(), g.maths(), g.period1(), componentOf(plan(g, g.class1A(), plan, g.lead()), 0), "Exam", 100, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 70));
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/assessments/" + exam + "/publish", g.lead(), null, 409)).isEqualTo("grading.marklist_required");
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 409))
			.isEqualTo("grading.marklist_required");
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/unpublish", g.admin(),
				map("subjectId", g.maths(), "academicPeriodId", g.period1(), "reasonCode", "OTHER"), 409)).isEqualTo("grading.marklist_required");
		// nothing reaches the child before the marklist is published
		JsonNode results = get(g.grading() + "/results", g.studentA1());
		assertThat(results.get("items")).isEmpty();
	}

	@Test
	void theSchemeRoundsTheComputedScoreByItsOwnRule() throws Exception {
		G g = g("plan-rounding");
		JsonNode scheme = call(HttpMethod.POST, g.grading() + "/schemes", g.admin(), map("name", "Whole marks", "schemeType", "PERCENTAGE", "roundingPlaces", 0,
				"roundingMode", "CEILING", "bands", List.of()), 201);
		assertThat(scheme.get("roundingPlaces").asInt()).isZero();
		assertThat(scheme.get("roundingMode").asString()).isEqualTo("CEILING");
		UUID plan = id(call(HttpMethod.POST, plans(g, g.class1A()), g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1(), "gradingSchemeId", id(scheme),
				"components", List.of(comp("Exam", "FINAL", 100, 3, 0))), 201));
		call(HttpMethod.POST, plans(g, g.class1A()) + "/" + plan + "/activate", g.lead(), null, 200);
		UUID exam = linked(g, g.class1A(), g.maths(), g.period1(), componentOf(plan(g, g.class1A(), plan, g.lead()), 0), "Exam", 3, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 1));
		// 1 of 3 is 33.33...: rounded up to whole marks by the scheme
		JsonNode lines = call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		for (JsonNode l : lines.get("periodGrades")) {
			if (g.a1().toString().equals(l.get("studentId").asString())) {
				assertThat(dec(l.get("computedScore"))).isEqualByComparingTo("34");
			}
		}
		// a scheme that a plan uses cannot be deleted
		assertThat(failure(HttpMethod.DELETE, g.grading() + "/schemes/" + id(scheme), g.admin(), null, 409)).isEqualTo("grading.scheme_in_use");
	}

}
