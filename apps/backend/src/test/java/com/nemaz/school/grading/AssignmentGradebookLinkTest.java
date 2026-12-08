package com.nemaz.school.grading;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import tools.jackson.databind.JsonNode;

import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** An assignment that counts in the gradebook (the M17/M18 link): the choice, the flow of marks, publication and the locks. */
@IntegrationTest
class AssignmentGradebookLinkTest extends GradingTestSupport {

	private G school(String label) throws Exception {
		G g = g(label);
		this.configuration.setFeatureOverride("assignments", SettingScope.school(g.schoolId()), true, null,
				this.personas.platformAdmin().userId());
		return g;
	}

	private UUID assignment(G g, Persona by, Object... extra) throws Exception {
		Map<String, Object> body = map("classId", g.class1A(), "subjectId", g.maths(), "academicPeriodId", g.period1(), "assignmentType",
				"HOMEWORK", "title", "Fractions", "mode", "PUBLISH", "dueAt", this.clock.instant().plus(Duration.ofDays(3)).toString());
		body.putAll(map(extra));
		return id(call(HttpMethod.POST, g.base() + "/assignments", by, body, 201));
	}

	private static String link(G g, UUID assignment) {
		return g.base() + "/assignments/" + assignment + "/gradebook";
	}

	private static String one(G g, UUID assignment) {
		return g.base() + "/assignments/" + assignment;
	}

	private UUID count(G g, UUID assignment, Persona by, Object... extra) throws Exception {
		Map<String, Object> body = map("maxScore", 10, "weight", 1);
		body.putAll(map(extra));
		return id(call(HttpMethod.PUT, link(g, assignment), by, body, 200).get("assessment"));
	}

	private UUID group(G g, UUID assignment, UUID... members) throws Exception {
		return id(call(HttpMethod.POST, one(g, assignment) + "/groups", g.lead(), map("name", "Team 1", "memberIds", List.of(members)), 201));
	}

	private void groupMark(G g, UUID assignment, UUID group, Object score, int status, Object... extra) throws Exception {
		Map<String, Object> body = map("score", score);
		body.putAll(map(extra));
		call(HttpMethod.PUT, one(g, assignment) + "/groups/" + group + "/mark", g.lead(), body, status);
	}

	private String score(G g, UUID assessment, UUID student) throws Exception {
		JsonNode r = resultOf(g, g.class1A(), assessment, student, g.lead());
		if (r == null) {
			return "none";
		}
		if (r.get("absent").asBoolean()) {
			return "absent";
		}
		if (r.get("excused").asBoolean()) {
			return "excused";
		}
		return nothing(r, "score") ? "blank" : r.get("score").decimalValue().stripTrailingZeros().toPlainString();
	}

	private JsonNode family(G g, Persona who, UUID student) throws Exception {
		return get(g.grading() + "/results" + ((student != null) ? "?studentId=" + student : ""), who).get("items");
	}

	@Test
	void individualMarksCountAndFamiliesSeeThemOnlyAfterPublication() throws Exception {
		G g = school("link-individual");
		UUID a = assignment(g, g.mathsTeacher());
		assertThat(nothing(get(link(g, a), g.mathsTeacher()), "assessment")).isTrue();
		// a MISSING mark given before the choice comes in with it
		call(HttpMethod.PUT, one(g, a) + "/students/" + g.a2() + "/mark", g.mathsTeacher(), map("status", "MISSING"), 200);
		UUID assessment = count(g, a, g.mathsTeacher());
		JsonNode view = get(g.cls(g.class1A()) + "/assessments/" + assessment, g.lead());
		assertThat(view.get("assessmentType").asString()).isEqualTo("ASSIGNMENT");
		assertThat(view.get("title").asString()).isEqualTo("Fractions");
		assertThat(view.get("assignmentId").asString()).isEqualTo(a.toString());
		assertThat(view.get("subjectId").asString()).isEqualTo(g.maths().toString());
		assertThat(view.get("academicPeriodId").asString()).isEqualTo(g.period1().toString());
		assertThat(score(g, assessment, g.a2())).isEqualTo("absent");
		call(HttpMethod.PUT, one(g, a) + "/students/" + g.a2() + "/mark", g.mathsTeacher(), map("status", "EXCUSED"), 200);
		assertThat(score(g, assessment, g.a2())).isEqualTo("excused");
		call(HttpMethod.DELETE, one(g, a) + "/students/" + g.a2() + "/mark", g.mathsTeacher(), null, 204);
		assertThat(score(g, assessment, g.a2())).isEqualTo("blank");
		enter(g, g.class1A(), assessment, g.mathsTeacher(), mark(g.a1(), 8));
		// nothing before publication
		assertThat(family(g, g.studentA1(), null)).isEmpty();
		assertThat(family(g, g.gA1(), g.a1())).isEmpty();
		publishAssessment(g, g.class1A(), assessment, g.mathsTeacher());
		assertThat(family(g, g.studentA1(), null)).hasSize(1);
		assertThat(family(g, g.gA1(), g.a1()).get(0).get("title").asString()).isEqualTo("Fractions");
		// published marks are never changed from the assignment: the whole change is refused
		assertThat(failure(HttpMethod.PUT, one(g, a) + "/students/" + g.a1() + "/mark", g.mathsTeacher(), map("status", "EXCUSED"), 409))
			.isEqualTo("grading.assessment_published");
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_submissions where assignment_id = ? and student_id = ?", Integer.class,
				a, g.a1())).isZero();
		assertThat(score(g, assessment, g.a1())).isEqualTo("8");
		assertThat(failure(HttpMethod.PUT, link(g, a), g.mathsTeacher(), map("weight", 5), 409)).isEqualTo("grading.assessment_published");
	}

	@Test
	void groupMarksBecomeOneResultPerMemberAndFollowTheGroups() throws Exception {
		G g = school("link-group");
		UUID a = assignment(g, g.lead(), "groupWork", true);
		UUID team = group(g, a, g.a1(), g.a2());
		groupMark(g, a, team, 7, 200, "adjustments", List.of(map("studentId", g.a2(), "score", 9.5)));
		UUID assessment = count(g, a, g.lead());
		assertThat(score(g, assessment, g.a1())).isEqualTo("7");
		assertThat(score(g, assessment, g.a2())).isEqualTo("9.5");
		groupMark(g, a, team, 6, 200);
		assertThat(score(g, assessment, g.a1())).isEqualTo("6");
		assertThat(score(g, assessment, g.a2())).isEqualTo("6");
		// above the maximum: neither side changes
		groupMark(g, a, team, 11, 409);
		assertThat(score(g, assessment, g.a1())).isEqualTo("6");
		assertThat(this.jdbc.queryForObject("select score from assignment_group_marks where group_id = ?", java.math.BigDecimal.class, team))
			.isEqualByComparingTo("6");
		// a member who leaves the group loses its score
		call(HttpMethod.PATCH, one(g, a) + "/groups/" + team, g.lead(), map("memberIds", List.of(g.a1())), 200);
		assertThat(score(g, assessment, g.a2())).isEqualTo("blank");
		// after publication the group's mark and members that would change a result are locked; an equal mark is no change
		publishAssessment(g, g.class1A(), assessment, g.lead());
		groupMark(g, a, team, 6, 200);
		groupMark(g, a, team, 5, 409);
		assertThat(failure(HttpMethod.DELETE, one(g, a) + "/groups/" + team + "/mark", g.lead(), null, 409)).isEqualTo("grading.assessment_published");
		assertThat(failure(HttpMethod.PATCH, one(g, a) + "/groups/" + team, g.lead(), map("memberIds", List.of(g.a1(), g.a2())), 409))
			.isEqualTo("grading.assessment_published");
		assertThat(score(g, assessment, g.a1())).isEqualTo("6");
	}

	@Test
	void anExistingAssessmentIsTakenOnlyWhenNothingWouldBeOverwritten() throws Exception {
		G g = school("link-existing");
		UUID a = assignment(g, g.lead(), "groupWork", true);
		UUID team = group(g, a, g.a1(), g.a2());
		groupMark(g, a, team, 7, 200);
		UUID other = assessment(g, g.class1A(), g.maths(), g.period1(), "Paper", 10, 1.0, g.lead());
		enter(g, g.class1A(), other, g.lead(), mark(g.a1(), 3));
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("assessmentId", other), 409)).isEqualTo("grading.assignment_marks_conflict");
		UUID english = assessment(g, g.class1A(), g.english(), g.period1(), "Essay", 10, 1.0, g.lead());
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("assessmentId", english), 409)).isEqualTo("grading.assignment_not_linkable");
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("assessmentId", other, "maxScore", 10), 400))
			.isEqualTo("grading.assignment_link_invalid");
		UUID small = assessment(g, g.class1A(), g.maths(), g.period1(), "Small", 5, 1.0, g.lead());
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("assessmentId", small), 409)).isEqualTo("grading.assignment_mark_above_maximum");
		assertThat(nothing(get(link(g, a), g.lead()), "assessment")).isTrue();
		UUID empty = assessment(g, g.class1A(), g.maths(), g.period1(), "Empty", 10, 1.0, g.lead());
		call(HttpMethod.PUT, link(g, a), g.lead(), map("assessmentId", empty), 200);
		assertThat(score(g, empty, g.a1())).isEqualTo("7");
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("assessmentId", other), 409)).isEqualTo("grading.assignment_already_linked");
		// unlinking keeps the teacher's assessment and its marks
		call(HttpMethod.DELETE, link(g, a), g.lead(), null, 204);
		assertThat(score(g, empty, g.a1())).isEqualTo("7");
		assertThat(failure(HttpMethod.DELETE, link(g, a), g.lead(), null, 404)).isEqualTo("grading.assignment_not_linked");
	}

	@Test
	void editingAndDeletingTheAssignmentNeverDestroysMarks() throws Exception {
		G g = school("link-delete");
		UUID draft = assignment(g, g.lead(), "mode", "DRAFT");
		UUID assessment = count(g, draft, g.lead());
		call(HttpMethod.PATCH, one(g, draft), g.lead(), map("title", "Decimals"), 200);
		assertThat(get(g.cls(g.class1A()) + "/assessments/" + assessment, g.lead()).get("title").asString()).isEqualTo("Decimals");
		assertThat(failure(HttpMethod.PATCH, one(g, draft), g.lead(), map("subjectId", g.english()), 409)).isEqualTo("assignments.gradebook_linked");
		// no mark: the assessment made for it goes with it
		call(HttpMethod.DELETE, one(g, draft), g.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from assessments where id = ?", Integer.class, assessment)).isZero();
		UUID marked = assignment(g, g.lead(), "mode", "DRAFT");
		UUID kept = count(g, marked, g.lead());
		enter(g, g.class1A(), kept, g.lead(), mark(g.a1(), 4));
		call(HttpMethod.DELETE, one(g, marked), g.lead(), null, 204);
		assertThat(score(g, kept, g.a1())).isEqualTo("4");
		assertThat(nothing(get(g.cls(g.class1A()) + "/assessments/" + kept, g.lead()), "assignmentId")).isTrue();
	}

	@Test
	void finishedPeriodsAndMarklistsAreRespected() throws Exception {
		G g = school("link-finished");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Exam", 10, 1.0, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 5));
		publishAssessment(g, g.class1A(), exam, g.lead());
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.lead(),
				map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		UUID a = assignment(g, g.lead());
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("maxScore", 10), 409)).isEqualTo("grading.period_grades_published");
		// another period of the same subject is open
		call(HttpMethod.PUT, link(g, a), g.lead(), map("maxScore", 10, "academicPeriodId", g.period2()), 200);
		assertThat(failure(HttpMethod.PUT, link(g, a), g.lead(), map("academicPeriodId", g.period1()), 409))
			.isEqualTo("grading.period_grades_published");
	}

	@Test
	void onlyTheReviewingTeachersChooseAndTheSwitchesAreRespected() throws Exception {
		G g = school("link-access");
		UUID a = assignment(g, g.mathsTeacher());
		Map<String, Object> body = map("maxScore", 10);
		for (Persona who : List.of(g.englishTeacher(), g.assistant(), g.admin(), g.studentA1(), g.gA1())) {
			assertThat(statusOf(HttpMethod.GET, link(g, a), who, null)).as(who.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.PUT, link(g, a), who, body)).as(who.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.DELETE, link(g, a), who, null)).as(who.name()).isEqualTo(403);
		}
		for (Persona who : List.of(g.outsider(), g.otherAdmin(), g.teacherB())) {
			assertThat(statusOf(HttpMethod.GET, link(g, a), who, null)).as(who.name()).isEqualTo(404);
			assertThat(statusOf(HttpMethod.PUT, link(g, a), who, body)).as(who.name()).isEqualTo(404);
		}
		assertThat(failure(HttpMethod.PUT, link(g, a), g.mathsTeacher(), map(), 400)).isEqualTo("grading.max_score_required");
		assertThat(failure(HttpMethod.PUT, link(g, a), g.mathsTeacher(), map("maxScore", 10, "subjectId", g.english()), 400))
			.isEqualTo("grading.subject_invalid");
		this.configuration.setFeatureOverride("grading", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(get(link(g, a), g.mathsTeacher()).get("enabled").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.PUT, link(g, a), g.mathsTeacher(), body, 403)).isEqualTo("grading.feature_disabled");
	}

}
