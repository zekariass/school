package com.nemaz.school.grading;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Publication to families: unpublished results are invisible to the student and every kind of guardian, published ones are read by
 * the child and by ACTIVE, unrestricted guardians with academics, only for that child; the generic notification; taking results back.
 */
@IntegrationTest
class GradingPublicationTest extends GradingTestSupport {

	private JsonNode results(G g, Persona as, UUID student) throws Exception {
		return get(g.grading() + "/results" + ((student != null) ? "?studentId=" + student : ""), as);
	}

	private UUID publishedExam(G g, String title) throws Exception {
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), title, 40, 50.0, g.mathsTeacher());
		enter(g, g.class1A(), exam, g.mathsTeacher(), map("studentId", g.a1(), "score", 34, "feedback", "Good work"), map("studentId", g.a2(), "score", 12));
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		return exam;
	}

	@Test
	void unpublishedResultsAreInvisibleToEveryFamilyMember() throws Exception {
		G g = g("pub1");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Secret", 40, 50.0, g.mathsTeacher());
		enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 34), mark(g.a2(), 12));
		assertThat(results(g, g.studentA1(), null).get("items")).isEmpty();
		assertThat(results(g, g.studentA1(), g.a1()).get("items")).isEmpty();
		for (Persona guardian : List.of(g.gA1(), g.gA1Second())) {
			assertThat(results(g, guardian, g.a1()).get("items")).isEmpty();
		}
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1())).isEmpty();
		// computing period grades does not publish them either
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/compute", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1())).isEmpty();
		assertThat(this.jdbc.queryForObject("select count(*) from assessment_results where assessment_id = ? and status = 'DRAFT'", Integer.class, exam)).isEqualTo(2);
	}

	@Test
	void aPublishedResultIsReadByTheChildAndTheChildsGuardiansOnly() throws Exception {
		G g = g("pub2");
		publishedExam(g, "Unit test");
		// the child reads their own (with or without naming themselves) and the guardians read the child's
		for (JsonNode items : List.of(results(g, g.studentA1(), null).get("items"), results(g, g.studentA1(), g.a1()).get("items"),
				results(g, g.gA1(), g.a1()).get("items"), results(g, g.gA1Second(), g.a1()).get("items"))) {
			assertThat(items).hasSize(1);
			JsonNode r = items.get(0);
			assertThat(r.get("title").asString()).isEqualTo("Unit test");
			assertThat(dec(r.get("score"))).isEqualByComparingTo("34");
			assertThat(dec(r.get("maxScore"))).isEqualByComparingTo("40");
			assertThat(r.get("gradeLabel").asString()).isNotBlank();
			assertThat(r.get("feedback").asString()).isEqualTo("Good work");
			assertThat(r.get("className").asString()).isEqualTo("1A");
			assertThat(r.get("subjectName").asString()).isEqualTo("Maths");
			// nothing about the class: no rank, average, weight or other child
			assertThat(r.propertyNames()).doesNotContain("rank", "average", "classAverage", "weight", "studentId");
		}
		// the other child of the class reads theirs, not the first child's
		assertThat(dec(results(g, g.studentA2(), null).get("items").get(0).get("score"))).isEqualByComparingTo("12");
		assertThat(dec(results(g, g.gA2(), g.a2()).get("items").get(0).get("score"))).isEqualByComparingTo("12");
		assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.studentA2(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gA2(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a2(), g.gA1(), null, 404)).isEqualTo("grading.student_not_found");
		// a guardian must say which child
		assertThat(failure(HttpMethod.GET, g.grading() + "/results", g.gA1(), null, 400)).isEqualTo("grading.student_required");
		// a student of another class, and of no class
		assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.studentB1(), null, 404)).isEqualTo("grading.student_not_found");
	}

	@Test
	void aGuardianWithoutAcademicsARestrictedOrEndedLinkAndStrangersSeeNothing() throws Exception {
		G g = g("pub3");
		publishedExam(g, "Unit test");
		for (Persona p : List.of(g.gNoAcademics(), g.gRestricted(), g.gRevoked(), g.gPending(), g.outsider(), g.otherAdmin(), g.admin(), g.lead(), g.mathsTeacher())) {
			assertThat(failure(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), p, null, 404)).as("results for " + p.userId())
				.isEqualTo("grading.student_not_found");
			assertThat(failure(HttpMethod.GET, g.grading() + "/period-grades?studentId=" + g.a1(), p, null, 404)).isEqualTo("grading.student_not_found");
		}
		// a link that turns restricted (or loses academics) stops working on the next call, whatever was published before
		assertThat(results(g, g.gA1(), g.a1()).get("items")).hasSize(1);
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", g.gA1().userId());
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gA1(), null)).isEqualTo(404);
		assertThat(results(g, g.gA1Second(), g.a1()).get("items")).hasSize(1);
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ?", g.gA1Second().userId());
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gA1Second(), null)).isEqualTo(404);
		// the capabilities tell such a guardian nothing either
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/capabilities", g.gNoAcademics(), null)).isEqualTo(404);
	}

	@Test
	void aTransferredChildStaysReadableToTheGuardianButNotToThemselves() throws Exception {
		G g = g("pub4");
		publishedExam(g, "Unit test");
		this.jdbc.update("update school_students set status = 'TRANSFERRED', left_on = current_date where student_id = ?", g.a1());
		assertThat(results(g, g.gA1(), g.a1()).get("items")).hasSize(1);
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/results", g.studentA1(), null)).isEqualTo(400);
		this.jdbc.update("update school_students set status = 'WITHDRAWN', left_on = current_date where student_id = ?", g.a1());
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gA1(), null)).isEqualTo(404);
	}

	@Test
	void absentAndExcusedAreShownAndABlankRowIsNot() throws Exception {
		G g = g("pub5");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Quiz", 10, null, g.lead());
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a1(), "absent", true), map("studentId", g.a2(), "score", 3));
		// a blank row (mark cleared) stays out
		enter(g, g.class1A(), exam, g.lead(), map("studentId", g.a2(), "expectedVersion", 0));
		publishAssessment(g, g.class1A(), exam, g.lead());
		JsonNode a1 = results(g, g.studentA1(), null).get("items").get(0);
		assertThat(a1.get("absent").asBoolean()).isTrue();
		assertThat(nothing(a1, "score")).isTrue();
		assertThat(results(g, g.studentA2(), null).get("items")).isEmpty();
		// nothing to publish without a mark
		UUID empty = assessment(g, g.class1A(), g.maths(), g.period1(), "Nothing", 10, null, g.lead());
		assertThat(failure(HttpMethod.POST, g.assessments() + "/" + empty + "/publish", g.lead(), null, 409)).isEqualTo("grading.nothing_to_publish");
		assertThat(failure(HttpMethod.POST, g.assessments() + "/" + exam + "/publish", g.lead(), null, 409)).isEqualTo("grading.assessment_published");
	}

	@Test
	void takingResultsBackIsAManagersAndHidesThemAgain() throws Exception {
		G g = g("pub6");
		UUID exam = publishedExam(g, "Unit test");
		call(HttpMethod.POST, g.cls(g.class1A()) + "/period-grades/publish", g.mathsTeacher(), map("subjectId", g.maths(), "academicPeriodId", g.period1()), 200);
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1())).hasSize(1);
		String url = g.assessments() + "/" + exam + "/unpublish";
		// a teacher does not (that is an amendment, M40); a reason code is required
		assertThat(failure(HttpMethod.POST, url, g.mathsTeacher(), map("reasonCode", "ENTERED_IN_ERROR"), 403)).isEqualTo("grading.not_allowed");
		assertThat(statusOf(HttpMethod.POST, url, g.admin(), map())).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, url, g.studentA1(), map("reasonCode", "OTHER"))).isEqualTo(403);
		JsonNode back = call(HttpMethod.POST, url, g.admin(), map("reasonCode", "ENTERED_IN_ERROR"), 200);
		assertThat(back.get("status").asString()).isEqualTo("GRADING");
		assertThat(nothing(back, "resultsPublishedAt")).isTrue();
		assertThat(results(g, g.studentA1(), null).get("items")).isEmpty();
		// the period grades built on it went back too
		assertThat(get(g.grading() + "/period-grades?studentId=" + g.a1(), g.gA1())).isEmpty();
		assertThat(failure(HttpMethod.POST, url, g.admin(), map("reasonCode", "OTHER"), 409)).isEqualTo("grading.assessment_not_published");
		// the teacher corrects the mark and publishes again
		JsonNode fixed = enter(g, g.class1A(), exam, g.mathsTeacher(), markAt(g.a1(), 36, 2));
		assertThat(fixed.get("saved").asInt()).isEqualTo(1);
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		assertThat(dec(results(g, g.studentA1(), null).get("items").get(0).get("score"))).isEqualByComparingTo("36");
		// the audit entry has the reason code and no mark
		String audit = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'grading.assessment.unpublish' and target_id = ?", String.class, exam);
		assertThat(this.json.readTree(audit).propertyNames()).containsExactlyInAnyOrder("reason", "classId", "periodGrades");
		assertThat(audit).contains("ENTERED_IN_ERROR");
	}

	@Test
	void theListPagesNewestFirstWithoutRepeats() throws Exception {
		G g = g("pub7");
		Set<String> titles = new HashSet<>();
		for (int i = 1; i <= 3; i++) {
			UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Exam " + i, 10, null, g.lead());
			enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), i));
			publishAssessment(g, g.class1A(), exam, g.lead());
			Thread.sleep(5);
		}
		JsonNode page1 = get(g.grading() + "/results?limit=2", g.studentA1());
		assertThat(page1.get("items")).hasSize(2);
		assertThat(page1.get("items").get(0).get("title").asString()).isEqualTo("Exam 3");
		assertThat(page1.get("nextCursor").asString()).isNotBlank();
		JsonNode page2 = get(g.grading() + "/results?limit=2&cursor=" + page1.get("nextCursor").asString(), g.studentA1());
		assertThat(page2.get("items")).hasSize(1);
		assertThat(page2.get("items").get(0).get("title").asString()).isEqualTo("Exam 1");
		assertThat(page2.get("nextCursor")).isNull();
		page1.get("items").forEach((n) -> titles.add(n.get("title").asString()));
		page2.get("items").forEach((n) -> titles.add(n.get("title").asString()));
		assertThat(titles).hasSize(3);
		assertThat(statusOf(HttpMethod.GET, g.grading() + "/results?cursor=nonsense", g.studentA1(), null)).isEqualTo(400);
		// a filter by subject
		assertThat(get(g.grading() + "/results?subjectId=" + g.english(), g.studentA1()).get("items")).isEmpty();
	}

	@Test
	void publicationTellsStudentsAndGuardiansGenerically() throws Exception {
		G g = g("pub8");
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Confidential title", 40, null, g.mathsTeacher());
		enter(g, g.class1A(), exam, g.mathsTeacher(), mark(g.a1(), 34));
		publishAssessment(g, g.class1A(), exam, g.mathsTeacher());
		awaitInbox(g.studentA1().userId(), 1);
		awaitInbox(g.gA1().userId(), 1);
		awaitInbox(g.gA1Second().userId(), 1);
		settle(g.schoolId());
		// nobody else: not the classmate without a result, the restricted, academics-less, revoked and pending guardians, the staff
		for (Persona p : List.of(g.studentA2(), g.gA2(), g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.lead(), g.mathsTeacher(), g.admin())) {
			assertThat(inbox(p.userId())).as("inbox of " + p.userId()).isEmpty();
		}
		JsonNode n = inbox(g.gA1().userId()).get(0);
		String text = (n.get("title").asString() + " " + n.get("body").asString()).toLowerCase();
		for (String secret : List.of("confidential", "maths", "34", "abel", "40", "exam", "1a")) {
			assertThat(text).as("notification text must not carry " + secret).doesNotContain(secret);
		}
		assertThat(n.get("data").asString().toLowerCase()).doesNotContain("score", "confidential", "maths", "abel");
		// publishing again (another assessment) tells them again, once
		UUID second = assessment(g, g.class1A(), g.maths(), g.period1(), "Second", 10, null, g.mathsTeacher());
		enter(g, g.class1A(), second, g.mathsTeacher(), mark(g.a1(), 5));
		publishAssessment(g, g.class1A(), second, g.mathsTeacher());
		awaitInbox(g.gA1().userId(), 2);
	}

	@Test
	void theSchoolCanSwitchTheNotificationOff() throws Exception {
		G g = g("pub9");
		setting(g.schoolId(), "grading.notify_on_publish", false);
		UUID exam = assessment(g, g.class1A(), g.maths(), g.period1(), "Quiet", 10, null, g.lead());
		enter(g, g.class1A(), exam, g.lead(), mark(g.a1(), 5));
		publishAssessment(g, g.class1A(), exam, g.lead());
		settle(g.schoolId());
		assertThat(inbox(g.gA1().userId())).isEmpty();
		assertThat(inbox(g.studentA1().userId())).isEmpty();
		// the result is still readable
		assertThat(results(g, g.gA1(), g.a1()).get("items")).hasSize(1);
	}

}
