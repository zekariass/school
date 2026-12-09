package com.nemaz.school.grading;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The marklist workflow: DRAFT, SUBMITTED, (APPROVED), PUBLISHED, REOPENED; what each step locks; the approver is never the submitter;
 * published together; who may do what; unpublished marks invisible to families; the generic notification; reports.
 */
@IntegrationTest
class MarklistWorkflowTest extends MarklistTestSupport {

	/** A plan with two components (a quiz and a final), a marked assessment in each, and an open marklist. */
	private record Setup(UUID plan, UUID quizComponent, UUID finalComponent, UUID quiz, UUID fin, UUID marklist) {
	}

	private Setup setup(G g) throws Exception {
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.mathsTeacher(), comp("Quiz", "QUIZ", 40, 10, 0), comp("Final", "FINAL", 60, 50, 0));
		JsonNode view = plan(g, g.class1A(), plan, g.mathsTeacher());
		UUID quizComponent = componentOf(view, 0);
		UUID finalComponent = componentOf(view, 1);
		UUID quiz = linked(g, g.class1A(), g.maths(), g.period1(), quizComponent, "Quiz", 10, g.mathsTeacher());
		UUID fin = linked(g, g.class1A(), g.maths(), g.period1(), finalComponent, "Final", 50, g.mathsTeacher());
		enter(g, g.class1A(), quiz, g.mathsTeacher(), mark(g.a1(), 8), mark(g.a2(), 5));
		enter(g, g.class1A(), fin, g.mathsTeacher(), mark(g.a1(), 40), mark(g.a2(), 30));
		UUID marklist = openMarklist(g, g.class1A(), g.maths(), g.period1(), g.mathsTeacher());
		return new Setup(plan, quizComponent, finalComponent, quiz, fin, marklist);
	}

	@Test
	void theWorkflowGoesDraftSubmittedPublishedAndLocksTheMarksAtEachStep() throws Exception {
		G g = g("ml-flow");
		Setup s = setup(g);
		JsonNode draft = sheet(g, g.class1A(), s.marklist(), g.mathsTeacher());
		assertThat(draft.get("marklist").get("status").asString()).isEqualTo("DRAFT");
		assertThat(draft.get("marklist").get("can").get("submit").asBoolean()).isTrue();
		assertThat(draft.get("marklist").get("can").get("publish").asBoolean()).isFalse();
		// Abel: quiz 80, final 80 -> (80 * 40 + 80 * 60) / 100 = 80 ; Bethlehem: quiz 50, final 60 -> 56
		assertThat(dec(rowOf(draft, g.a1()).get("components").get(0).get("percent"))).isEqualByComparingTo("80");
		assertThat(dec(rowOf(draft, g.a1()).get("components").get(0).get("marks"))).isEqualByComparingTo("8");
		// only the draft lines exist after a computation; the sheet shows what is stored
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		JsonNode computed = sheet(g, g.class1A(), s.marklist(), g.mathsTeacher());
		assertThat(dec(rowOf(computed, g.a1()).get("score"))).isEqualByComparingTo("80");
		assertThat(dec(rowOf(computed, g.a2()).get("score"))).isEqualByComparingTo("56");
		// families see nothing yet
		assertThat(get(g.grading() + "/results", g.studentA1()).get("items")).isEmpty();
		assertThat(get(g.grading() + "/period-grades", g.studentA1())).isEmpty();
		// submitting locks entry: marks, overrides and the plan
		JsonNode submitted = step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		assertThat(submitted.get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(submitted.get("submittedBy").asString()).isEqualTo(g.mathsTeacherId().toString());
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + s.quiz() + "/results", g.mathsTeacher(),
				map("entries", List.of(markAt(g.a1(), 9, 0))), 409)).isEqualTo("grading.marklist_locked");
		assertThat(failure(HttpMethod.PATCH, g.cls(g.class1A()) + "/assessments/" + s.quiz(), g.mathsTeacher(), map("title", "Other"), 409)).isEqualTo("grading.marklist_locked");
		assertThat(failure(HttpMethod.PUT, plans(g, g.class1A()) + "/" + s.plan(), g.mathsTeacher(),
				map("components", List.of(comp("All", "FINAL", 100, 10, 0)), "reasonCode", "OTHER"), 409)).isEqualTo("grading.marklist_locked");
		JsonNode lines = sheet(g, g.class1A(), s.marklist(), g.mathsTeacher());
		UUID line = UUID.fromString(rowOf(lines, g.a1()).get("periodGradeId").asString());
		assertThat(rowOf(lines, g.a1()).get("periodGradeStatus").asString()).isEqualTo("FINAL");
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/period-grades/" + line + "/override", g.mathsTeacher(),
				map("finalScore", 90, "reasonCode", "OTHER"), 409)).isEqualTo("grading.marklist_locked");
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 409))
			.isEqualTo("grading.marklist_locked");
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/submit", g.mathsTeacher(), null, 409)).isEqualTo("grading.marklist_status");
		assertThat(get(g.grading() + "/results", g.studentA1()).get("items")).isEmpty();
		// publishing makes the assessments and the lines visible together, to the child and the right guardians
		JsonNode published = step(g, g.class1A(), s.marklist(), "publish", g.mathsTeacher(), 200);
		assertThat(published.get("status").asString()).isEqualTo("PUBLISHED");
		JsonNode results = get(g.grading() + "/results", g.studentA1()).get("items");
		assertThat(results).hasSize(2);
		JsonNode grades = get(g.grading() + "/period-grades", g.studentA1());
		assertThat(grades).hasSize(1);
		assertThat(dec(grades.get(0).get("score"))).isEqualByComparingTo("80");
		assertThat(get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items")).hasSize(2);
		assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gRestricted(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(get(g.cls(g.class1A()) + "/assessments/" + s.quiz(), g.mathsTeacher()).get("status").asString()).isEqualTo("PUBLISHED");
		// published: nothing changes by the old paths
		assertThat(failure(HttpMethod.POST, g.cls(g.class1A()) + "/assessments/" + s.quiz() + "/unpublish", g.admin(), map("reasonCode", "OTHER"), 409)).isEqualTo("grading.marklist_required");
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/reopen", g.admin(), map("reasonCode", "CORRECTION"), 409)).isEqualTo("grading.marklist_status");
		// the families were told once, generically (the school's name, no subject, no mark)
		awaitInbox(g.a1(), 1);
		awaitInbox(g.gA1().userId(), 1);
		settle(g.schoolId());
		assertThat(inbox(g.a1())).hasSize(1);
		for (JsonNode n : inbox(g.a1())) {
			// the words a family sees (the whole notification also holds ids, which may contain "80" by chance)
			String text = n.get("title").asString() + " " + n.get("body").asString();
			assertThat(text).doesNotContain("Maths").doesNotContain("80");
			assertThat(n.toString()).doesNotContain("Maths");
		}
		assertThat(inbox(g.gRestricted().userId())).isEmpty();
		assertThat(inbox(g.gNoAcademics().userId())).isEmpty();
	}

	@Test
	void aPlanCannotStartWhileGradesPublishedWithoutOneAreWithTheFamilies() throws Exception {
		G g = g("ml-released");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Test", 100, 100.0, g.mathsTeacher());
		enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 80));
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		Map<String, Object> group = map("subjectId", g.maths(), "academicPeriodId", g.period1());
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.mathsTeacher(), group, 200);
		UUID plan = id(createPlan(g, g.class1A(), g.maths(), g.period1(), g.mathsTeacher(), 201, comp("Final", "FINAL", 100, 100, 0)));
		String activate = plans(g, g.class1A()) + "/" + plan + "/activate";
		assertThat(failure(HttpMethod.POST, activate, g.mathsTeacher(), null, 409)).isEqualTo("grading.plan_period_published");
		// taken back by a manager, the plan may start
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/unpublish", g.admin(),
				map("subjectId", g.maths(), "academicPeriodId", g.period1(), "reasonCode", "CORRECTION"), 200);
		call(HttpMethod.POST, activate, g.mathsTeacher(), null, 200);
	}

	@Test
	void aGradeTheFamiliesAlreadySeeIsNotRewrittenByASubmittedMarklist() throws Exception {
		G g = g("ml-kept");
		Setup s = setup(g);
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		// data from before the activation was guarded: a released line in a group that has a plan
		this.jdbc.update("update period_grades set status = 'PUBLISHED', published_at = now() where student_id = ? and class_id = ?", g.a1(), g.class1A());
		enter(g, g.class1A(), s.quiz(), g.mathsTeacher(), markAt(g.a1(), 2, 0));
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		JsonNode seen = get(g.grading() + "/period-grades", g.studentA1());
		assertThat(dec(seen.get(0).get("score"))).isEqualByComparingTo("80");
	}

	@Test
	void theMarklistNeedsAnAssessmentInEveryComponentAndAMarkInEveryAssessment() throws Exception {
		G g = g("ml-complete");
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Quiz", "QUIZ", 40, 10, 0), comp("Final", "FINAL", 60, 50, 0));
		JsonNode view = plan(g, g.class1A(), plan, g.lead());
		UUID quiz = linked(g, g.class1A(), g.maths(), g.period1(), componentOf(view, 0), "Quiz", 10, g.lead());
		UUID marklist = openMarklist(g, g.class1A(), g.maths(), g.period1(), g.lead());
		enter(g, g.class1A(), quiz, g.lead(), mark(g.a1(), 8));
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + marklist + "/submit", g.lead(), null, 409)).isEqualTo("grading.component_empty");
		// the plan is locked by the quiz mark: joining it now needs a reason
		UUID fin = assessment(g, g.class1A(), g.maths(), g.period1(), "Final", 50, null, g.lead());
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + fin + "/component", g.lead(), map("componentId", componentOf(view, 1)), 400)).isEqualTo("grading.reason_required");
		link(g, g.class1A(), fin, componentOf(view, 1), "SCHOOL_POLICY", g.lead(), 200);
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + marklist + "/submit", g.lead(), null, 409)).isEqualTo("grading.marklist_incomplete");
		enter(g, g.class1A(), fin, g.lead(), mark(g.a1(), 40));
		step(g, g.class1A(), marklist, "submit", g.lead(), 200);
		// one marklist per subject and period; it needs an active plan
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()), g.lead(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 409)).isEqualTo("grading.marklist_exists");
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()), g.lead(), map("subjectId", g.english(), "academicPeriodId", g.period1()), 409)).isEqualTo("grading.plan_not_active");
	}

	@Test
	void whereTheSchoolRequiresApprovalTheApproverIsNeverTheSubmitter() throws Exception {
		G g = g("ml-approval");
		setting(g.schoolId(), "grading.marklist_approval_required", true);
		Setup s = setup(g);
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		// a teacher cannot approve; publication waits for approval
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/approve", g.lead(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/approve", g.mathsTeacher(), null)).isEqualTo(403);
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/publish", g.mathsTeacher(), null, 409)).isEqualTo("grading.approval_required");
		JsonNode submitted = sheet(g, g.class1A(), s.marklist(), g.admin()).get("marklist");
		assertThat(submitted.get("can").get("approve").asBoolean()).isTrue();
		assertThat(sheet(g, g.class1A(), s.marklist(), g.mathsTeacher()).get("marklist").get("can").get("approve").asBoolean()).isFalse();
		JsonNode approved = step(g, g.class1A(), s.marklist(), "approve", g.admin(), 200);
		assertThat(approved.get("status").asString()).isEqualTo("APPROVED");
		assertThat(approved.get("approvedBy").asString()).isEqualTo(g.admin().userId().toString());
		// the English teacher cannot publish a Maths marklist (not theirs to read)
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/publish", g.englishTeacher(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/publish", g.assistant(), null)).isEqualTo(403);
		assertThat(step(g, g.class1A(), s.marklist(), "publish", g.mathsTeacher(), 200).get("status").asString()).isEqualTo("PUBLISHED");
	}

	@Test
	void theSamePersonCannotSubmitAndApprove() throws Exception {
		G g = g("ml-same");
		setting(g.schoolId(), "grading.marklist_approval_required", true);
		Setup s = setup(g);
		// the administrator may grade any class, so may submit; then cannot approve their own submission
		step(g, g.class1A(), s.marklist(), "submit", g.admin(), 200);
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/approve", g.admin(), null, 409)).isEqualTo("grading.approver_same_person");
		assertThat(sheet(g, g.class1A(), s.marklist(), g.admin()).get("marklist").get("can").get("approve").asBoolean()).isFalse();
		// the database refuses it too
		assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> this.jdbc.update(
				"update subject_marklists set status = 'APPROVED', approved_by = submitted_by where id = ?", s.marklist()))).isNotNull();
		// a second administrator approves
		var second = this.personas.schoolAdmin(g.schoolId(), "ml-same-admin2");
		assertThat(step(g, g.class1A(), s.marklist(), "approve", second, 200).get("status").asString()).isEqualTo("APPROVED");
	}

	@Test
	void whereApprovalIsNotRequiredThereIsNothingToApprove() throws Exception {
		G g = g("ml-noapproval");
		Setup s = setup(g);
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		assertThat(failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/approve", g.admin(), null, 409)).isEqualTo("grading.approval_not_required");
	}

	@Test
	void aReopenedMarklistIsEditableAgainAndAUnpublishedOneToo() throws Exception {
		G g = g("ml-reopen");
		Setup s = setup(g);
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		// the submitter, the lead and an administrator may send it back; a student may not even see it
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/reopen", g.studentA1(), map("reasonCode", "CORRECTION"))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/reopen", g.assistant(), map("reasonCode", "CORRECTION"))).isEqualTo(403);
		JsonNode reopened = call(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/reopen", g.lead(), map("reasonCode", "CORRECTION"), 200);
		assertThat(reopened.get("status").asString()).isEqualTo("REOPENED");
		assertThat(reopened.get("reopenReasonCode").asString()).isEqualTo("CORRECTION");
		int version = resultOf(g, g.class1A(), s.quiz(), g.a1(), g.mathsTeacher()).get("version").asInt();
		JsonNode saved = enter(g, g.class1A(), s.quiz(), g.mathsTeacher(), markAt(g.a1(), 10, version));
		assertThat(codes(saved.get("outcomes"))).containsExactly("");
		assertThat(saved.get("saved").asInt()).isEqualTo(1);
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		step(g, g.class1A(), s.marklist(), "publish", g.mathsTeacher(), 200);
		// only a manager takes a published marklist back, with a reason; the marks return to drafts and the family sees nothing
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/unpublish", g.lead(), map("reasonCode", "OTHER"))).isEqualTo(403);
		JsonNode back = call(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/unpublish", g.admin(), map("reasonCode", "ENTERED_IN_ERROR"), 200);
		assertThat(back.get("status").asString()).isEqualTo("REOPENED");
		assertThat(get(g.grading() + "/results", g.studentA1()).get("items")).isEmpty();
		assertThat(get(g.grading() + "/period-grades", g.studentA1())).isEmpty();
		int again = resultOf(g, g.class1A(), s.quiz(), g.a1(), g.mathsTeacher()).get("version").asInt();
		assertThat(enter(g, g.class1A(), s.quiz(), g.mathsTeacher(), markAt(g.a1(), 9, again)).get("saved").asInt()).isEqualTo(1);
	}

	@Test
	void whoMayOpenReadAndRunAMarklist() throws Exception {
		G g = g("ml-who");
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		assertThat(plan).isNotNull();
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()), g.assistant(), map("subjectId", g.maths(), "academicPeriodId", g.period1()))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()), g.englishTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()), g.studentA1(), map("subjectId", g.maths(), "academicPeriodId", g.period1()))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()), g.otherAdmin(), map("subjectId", g.maths(), "academicPeriodId", g.period1()))).isIn(403, 404);
		assertThat(statusOf(HttpMethod.POST, marklists(g, g.class1A()), g.gA1(), map("subjectId", g.maths(), "academicPeriodId", g.period1()))).isIn(403, 404);
		UUID marklist = openMarklist(g, g.class1A(), g.maths(), g.period1(), g.mathsTeacher());
		String url = marklists(g, g.class1A()) + "/" + marklist;
		for (var reader : List.of(g.lead(), g.co(), g.mathsTeacher(), g.admin())) {
			assertThat(statusOf(HttpMethod.GET, url, reader, null)).isEqualTo(200);
		}
		assertThat(statusOf(HttpMethod.GET, url, g.englishTeacher(), null)).isEqualTo(404);
		for (var denied : List.of(g.assistant(), g.studentA1())) {
			assertThat(statusOf(HttpMethod.GET, url, denied, null)).isEqualTo(403);
		}
		for (var denied : List.of(g.gA1(), g.outsider(), g.otherAdmin(), g.teacherB())) {
			assertThat(statusOf(HttpMethod.GET, url, denied, null)).isIn(403, 404);
		}
		// a marklist of another class's id is not found through this class
		assertThat(statusOf(HttpMethod.GET, marklists(g, g.class1B()) + "/" + marklist, g.teacherB(), null)).isEqualTo(404);
		assertThat(get(marklists(g, g.class1A()), g.englishTeacher())).isEmpty();
		assertThat(get(marklists(g, g.class1A()), g.mathsTeacher())).hasSize(1);
	}

	@Test
	void statisticsAndTheCsvReportsCarryNoStudentInTheNumbers() throws Exception {
		G g = g("ml-reports");
		Setup s = setup(g);
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		JsonNode stats = get(marklists(g, g.class1A()) + "/" + s.marklist() + "/statistics", g.mathsTeacher());
		assertThat(stats.get("students").asInt()).isEqualTo(2);
		assertThat(dec(stats.get("mean"))).isEqualByComparingTo("68"); // (80 + 56) / 2
		assertThat(dec(stats.get("passRate"))).isEqualByComparingTo("100");
		assertThat(stats.toString()).doesNotContain(g.a1().toString()).doesNotContain(g.a2().toString());
		assertThat(statusOf(HttpMethod.GET, marklists(g, g.class1A()) + "/" + s.marklist() + "/statistics", g.studentA1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, marklists(g, g.class1A()) + "/" + s.marklist() + "/statistics", g.englishTeacher(), null)).isEqualTo(404);
		var response = perform(HttpMethod.GET, marklists(g, g.class1A()) + "/" + s.marklist() + "/report.csv", g.mathsTeacher(), null).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getContentType()).startsWith("text/csv");
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		String csv = response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertThat(csv).contains("Abel").contains("Bethlehem").contains("Quiz (%)");
		assertThat(statusOf(HttpMethod.GET, marklists(g, g.class1A()) + "/" + s.marklist() + "/report.csv", g.studentA1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, marklists(g, g.class1A()) + "/" + s.marklist() + "/report.csv", g.gA1(), null)).isIn(403, 404);
		// the audit entry of the export has ids and a count, no mark and no name (a mark is looked for as a value: the ids are
		// hexadecimal and may contain "80" by chance)
		String audit = this.jdbc.queryForList("select metadata::text from audit_logs where action = 'grading.marklist.export' and metadata::text like ?", String.class,
				"%" + g.class1A() + "%").toString();
		assertThat(audit).contains(g.class1A().toString()).doesNotContain("Abel").doesNotContainPattern(":\\s*\"?80(\\.0+)?\"?\\s*[,}]");
	}

	@Test
	void takingBackAnAssessmentOutsideThePlanLeavesThePublishedMarklistItsLinesAndResultsAlone() throws Exception {
		G g = g("ml-takeback");
		Setup s = setup(g);
		// an assessment of the group that is not part of the plan, released on its own
		UUID extra = assessment(g, g.class1A(), g.maths(), g.period1(), "Extra", 20, 10.0, g.mathsTeacher());
		enter(g, g.class1A(), extra, g.mathsTeacher(), mark(g.a1(), 15));
		publishAssessment(g, g.class1A(), extra, g.mathsTeacher());
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		step(g, g.class1A(), s.marklist(), "publish", g.mathsTeacher(), 200);
		assertThat(get(g.grading() + "/period-grades", g.studentA1())).hasSize(1);
		// the manager takes the extra assessment back: only that assessment returns to grading
		call(HttpMethod.POST, g.cls(g.class1A()) + "/assessments/" + extra + "/unpublish", g.admin(), map("reasonCode", "CORRECTION"), 200);
		assertThat(get(g.cls(g.class1A()) + "/assessments/" + extra, g.mathsTeacher()).get("status").asString()).isEqualTo("GRADING");
		assertThat(sheet(g, g.class1A(), s.marklist(), g.mathsTeacher()).get("marklist").get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(this.jdbc.queryForList("select distinct status from period_grades where class_id = ? and subject_id = ? and academic_period_id = ?", String.class,
				g.class1A(), g.maths(), g.period1())).containsExactly("PUBLISHED");
		assertThat(this.jdbc.queryForList("select distinct status from assessment_results where assessment_id in (?, ?)", String.class, s.quiz(), s.fin()))
			.containsExactly("PUBLISHED");
		// what the families see is still the released marklist
		JsonNode grades = get(g.grading() + "/period-grades", g.studentA1());
		assertThat(grades).hasSize(1);
		assertThat(dec(grades.get(0).get("score"))).isEqualByComparingTo("80");
		assertThat(get(g.grading() + "/results", g.studentA1()).get("items")).hasSize(2);
		// the marklist is still taken back as a whole, with its lines and results, by its own endpoint
		call(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/unpublish", g.admin(), map("reasonCode", "ENTERED_IN_ERROR"), 200);
		assertThat(get(g.grading() + "/period-grades", g.studentA1())).isEmpty();
	}

	@Test
	void aMarkBeingWrittenWhenTheMarklistIsSubmittedIsPartOfTheSubmittedResults() throws Exception {
		G g = g("ml-race");
		Setup s = setup(g);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection writer = this.jdbc.getDataSource().getConnection()) {
			writer.setAutoCommit(false);
			// a write in flight: it holds the assessment's lock and has already read the marklist as a draft
			try (Statement st = writer.createStatement()) {
				st.execute("select id from assessments where id = '" + s.quiz() + "' for update");
			}
			Future<JsonNode> submit = pool.submit(() -> step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200));
			long deadline = System.currentTimeMillis() + 15_000;
			while (System.currentTimeMillis() < deadline && this.jdbc.queryForObject(
					"select count(*) from pg_stat_activity where wait_event_type = 'Lock' and query like '%for update of a%'", Integer.class) == 0) {
				Thread.sleep(50);
			}
			// the submission waits for the write instead of results being finalized around it
			assertThat(submit.isDone()).isFalse();
			try (Statement st = writer.createStatement()) {
				st.execute("update assessment_results set score = 10, version = version + 1 where assessment_id = '" + s.quiz() + "' and student_id = '" + g.a1() + "'");
			}
			writer.commit();
			assertThat(submit.get(30, TimeUnit.SECONDS).get("status").asString()).isEqualTo("SUBMITTED");
		}
		finally {
			pool.shutdownNow();
		}
		// Abel: quiz 100, final 80 -> (100 * 40 + 80 * 60) / 100 = 88: the submitted line and the FINAL results carry the new mark
		JsonNode lines = sheet(g, g.class1A(), s.marklist(), g.mathsTeacher());
		assertThat(dec(rowOf(lines, g.a1()).get("score"))).isEqualByComparingTo("88");
		assertThat(this.jdbc.queryForList("select distinct status from assessment_results where assessment_id = ?", String.class, s.quiz())).containsExactly("FINAL");
		assertThat(failure(HttpMethod.PUT, g.cls(g.class1A()) + "/assessments/" + s.quiz() + "/results", g.mathsTeacher(),
				map("entries", List.of(markAt(g.a1(), 2, 0))), 409)).isEqualTo("grading.marklist_locked");
	}

	@Test
	void aResultThatLeftDraftSinceItWasReadIsNotOverwrittenByAWriteWithItsVersion() throws Exception {
		G g = g("ml-guard");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Test", 100, 100.0, g.mathsTeacher());
		enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 60));
		int version = resultOf(g, g.class1A(), exam, g.a1(), g.mathsTeacher()).get("version").asInt();
		// the stored result is no longer a draft (a state only the marklist workflow sets) while the writer still holds its version
		this.jdbc.update("update assessment_results set status = 'FINAL' where assessment_id = ? and student_id = ?", exam, g.a1());
		JsonNode saved = enter(g, g.class1A(), exam, g.mathsTeacher(), markAt(g.a1(), 90, version));
		assertThat(codes(saved.get("outcomes"))).containsExactly("grading.result_changed");
		assertThat(saved.get("conflicts").asInt()).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select score from assessment_results where assessment_id = ? and student_id = ?", java.math.BigDecimal.class, exam, g.a1()))
			.isEqualByComparingTo("60");
	}

	@Test
	void aTakenBackMarklistReturnsItsBlankRowsAndUnscoredLinesToDraftSoMarksCanBeEnteredAgain() throws Exception {
		G g = g("ml-blank");
		Setup s = setup(g);
		// a student with a row but no mark (feedback only): submitted as FINAL, and not promoted by the publication
		UUID a3 = newStudentIn(g, g.class1A(), "Chaltu");
		enter(g, g.class1A(), s.quiz(), g.mathsTeacher(), map("studentId", a3, "feedback", "Left early"));
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		step(g, g.class1A(), s.marklist(), "publish", g.mathsTeacher(), 200);
		call(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/unpublish", g.admin(), map("reasonCode", "ENTERED_IN_ERROR"), 200);
		assertThat(this.jdbc.queryForList("select distinct status from assessment_results where assessment_id in (?, ?)", String.class, s.quiz(), s.fin()))
			.containsExactly("DRAFT");
		assertThat(this.jdbc.queryForList("select distinct status from period_grades where class_id = ? and subject_id = ? and academic_period_id = ?", String.class,
				g.class1A(), g.maths(), g.period1())).containsExactly("DRAFT");
		int version = resultOf(g, g.class1A(), s.quiz(), a3, g.mathsTeacher()).get("version").asInt();
		JsonNode saved = enter(g, g.class1A(), s.quiz(), g.mathsTeacher(), markAt(a3, 7, version));
		assertThat(codes(saved.get("outcomes"))).containsExactly("");
		assertThat(saved.get("saved").asInt()).isEqualTo(1);
	}

	@Test
	void anAssignmentThatCountsGradesTheBlankRowOfATakenBackMarklistAndAConflictRefusesTheWholeChange() throws Exception {
		G g = g("ml-assign");
		this.configuration.setFeatureOverride("assignments", SettingScope.school(g.schoolId()), true, null, this.personas.platformAdmin().userId());
		Setup s = setup(g);
		UUID assignment = id(call(HttpMethod.POST, g.base() + "/assignments", g.mathsTeacher(), map("classId", g.class1A(), "subjectId", g.maths(),
				"academicPeriodId", g.period1(), "assignmentType", "HOMEWORK", "title", "Fractions", "mode", "PUBLISH",
				"dueAt", this.clock.instant().plus(Duration.ofDays(3)).toString()), 201));
		String assignmentUrl = g.base() + "/assignments/" + assignment;
		UUID assessment = id(call(HttpMethod.PUT, assignmentUrl + "/gradebook", g.mathsTeacher(), map("maxScore", 10, "weight", 1), 200).get("assessment"));
		enter(g, g.class1A(), assessment, g.mathsTeacher(), mark(g.a1(), 8));
		// a2 has a row with no mark: marked missing and taken back
		call(HttpMethod.PUT, assignmentUrl + "/students/" + g.a2() + "/mark", g.mathsTeacher(), map("status", "MISSING"), 200);
		call(HttpMethod.DELETE, assignmentUrl + "/students/" + g.a2() + "/mark", g.mathsTeacher(), null, 204);
		link(g, g.class1A(), assessment, s.quizComponent(), "SCHOOL_POLICY", g.mathsTeacher(), 200);
		step(g, g.class1A(), s.marklist(), "submit", g.mathsTeacher(), 200);
		step(g, g.class1A(), s.marklist(), "publish", g.mathsTeacher(), 200);
		call(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/unpublish", g.admin(), map("reasonCode", "ENTERED_IN_ERROR"), 200);
		// the grade given through the assignment reaches the gradebook
		call(HttpMethod.PUT, assignmentUrl + "/students/" + g.a2() + "/mark", g.mathsTeacher(), map("status", "MISSING"), 200);
		assertThat(resultOf(g, g.class1A(), assessment, g.a2(), g.mathsTeacher()).get("absent").asBoolean()).isTrue();
		// a result that changed since it was read refuses the whole change instead of being dropped from it
		this.jdbc.update("update assessment_results set status = 'FINAL' where assessment_id = ? and student_id = ?", assessment, g.a2());
		assertThat(failure(HttpMethod.PUT, assignmentUrl + "/students/" + g.a2() + "/mark", g.mathsTeacher(), map("status", "EXCUSED"), 409))
			.isEqualTo("grading.result_changed");
		assertThat(resultOf(g, g.class1A(), assessment, g.a2(), g.mathsTeacher()).get("excused").asBoolean()).isFalse();
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where assignment_id = ? and student_id = ? and status = 'EXCUSED'",
				Integer.class, assignment, g.a2())).isZero();
	}

	@Test
	void anAssessmentJoiningThePlanWhileTheMarklistIsSubmittedMakesTheSubmissionStartAgain() throws Exception {
		G g = g("ml-join");
		Setup s = setup(g);
		UUID extra = assessment(g, g.class1A(), g.maths(), g.period1(), "Late addition", 10, null, g.mathsTeacher());
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection writer = this.jdbc.getDataSource().getConnection()) {
			writer.setAutoCommit(false);
			try (Statement st = writer.createStatement()) {
				st.execute("select id from assessment_plans where id = '" + s.plan() + "' for update");
			}
			// the submission has locked the assessments it knows and waits for the plan row
			Future<String> submit = pool.submit(() -> failure(HttpMethod.POST, marklists(g, g.class1A()) + "/" + s.marklist() + "/submit", g.mathsTeacher(), null, 409));
			long deadline = System.currentTimeMillis() + 15_000;
			while (System.currentTimeMillis() < deadline && this.jdbc.queryForObject(
					"select count(*) from pg_stat_activity where wait_event_type = 'Lock' and query like '%from assessment_plans where id%for update%'", Integer.class) == 0) {
				Thread.sleep(50);
			}
			assertThat(submit.isDone()).isFalse();
			try (Statement st = writer.createStatement()) {
				st.execute("update assessments set assessment_plan_component_id = '" + s.quizComponent() + "' where id = '" + extra + "'");
			}
			writer.commit();
			assertThat(submit.get(30, TimeUnit.SECONDS)).isEqualTo("grading.plan_changed");
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(sheet(g, g.class1A(), s.marklist(), g.mathsTeacher()).get("marklist").get("status").asString()).isEqualTo("DRAFT");
		assertThat(this.jdbc.queryForList("select distinct status from assessment_results where assessment_id in (?, ?)", String.class, s.quiz(), s.fin()))
			.containsExactly("DRAFT");
	}

	@Test
	void takingBackAnAssessmentOrPeriodGradesWithoutAPlanRecomputesThePeriodResults() throws Exception {
		for (String how : List.of("assessment", "period-grades")) {
			G g = g("ml-results-" + how);
			UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Test", 100, 100.0, g.mathsTeacher());
			enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 70), mark(g.a2(), 90));
			publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
			call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
			computeResults(g, g.class1A(), g.period1(), g.lead());
			assertThat(this.jdbc.queryForObject("select subjects_counted from period_results where class_id = ? and student_id = ?", Integer.class, g.class1A(), g.a1()))
				.as(how).isEqualTo(1);
			if (how.equals("assessment")) {
				call(HttpMethod.POST, g.cls(g.class1A()) + "/assessments/" + exam + "/unpublish", g.admin(), map("reasonCode", "CORRECTION"), 200);
			}
			else {
				call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/unpublish", g.admin(),
						map("subjectId", g.maths(), "academicPeriodId", g.period1(), "reasonCode", "CORRECTION"), 200);
			}
			// the results no longer count the subject whose lines were taken back
			assertThat(this.jdbc.queryForObject("select subjects_counted from period_results where class_id = ? and student_id = ?", Integer.class, g.class1A(), g.a1()))
				.as(how).isNull();
			assertThat(this.jdbc.queryForObject("select total_score from period_results where class_id = ? and student_id = ?", java.math.BigDecimal.class, g.class1A(), g.a2()))
				.as(how).isNull();
		}
	}

}
