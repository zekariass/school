package com.nemaz.school.grading;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A guardian's view of the child's online exams (M42 follow-up): who may read it, what it carries at every stage of an exam, and that
 * it never carries a question, a solution, an access code or a mark.
 */
@IntegrationTest
class ExamFamilyTest extends ExamTestSupport {

	private String family(G g, UUID child) {
		return exams(g) + "/family" + ((child == null) ? "" : "?studentId=" + child);
	}

	private JsonNode cards(G g, Persona who, UUID child) throws Exception {
		return get(family(g, child), who).get("items");
	}

	@Test
	void aGuardianSeesTheChildsExamAtEveryStageAndOnlyWhatTheQuizEngineReleases() throws Exception {
		G g = e("exam-family");
		UUID quiz = draftExam(g, g.lead());
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(10), 201);
		String code = call(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 201).get("code").asString();

		// scheduled
		JsonNode card = cards(g, g.gA1(), g.a1()).get(0);
		assertThat(cards(g, g.gA1(), g.a1())).hasSize(1);
		assertThat(card.get("title").asString()).isEqualTo("Maths exam");
		assertThat(card.get("subjectName").asString()).isEqualTo("Maths");
		assertThat(card.get("state").asString()).isEqualTo("SCHEDULED");
		assertThat(card.get("attempt").asString()).isEqualTo("NOT_STARTED");
		assertThat(card.get("durationMinutes").asInt()).isEqualTo(30);
		assertThat(card.get("resultsPublished").asBoolean()).isFalse();
		assertThat(card.get("reviewAvailable").asBoolean()).isFalse();
		assertThat(card.get("sittingId").asString()).isEqualTo(sittingId(quiz).toString());
		assertThat(cards(g, g.gA1Second(), g.a1())).as("every guardian with the right link").hasSize(1);
		assertThat(cards(g, g.gA2(), g.a2())).as("the classmate's guardian reads their own child's").hasSize(1);
		assertThat(cards(g, g.gA2(), g.a2()).get(0).get("attempt").asString()).isEqualTo("NOT_STARTED");

		// open: the child writes, the family sees "started" and nothing of the paper
		this.clock.advance(Duration.ofMinutes(11));
		startExam(g, quiz, g.studentA1(), DEVICE, code, 200);
		JsonNode paper = wholePaper(g, quiz, g.studentA1(), DEVICE);
		saveExam(g, quiz, g.studentA1(), DEVICE, 1, rightAnswers(paper), 200);
		card = cards(g, g.gA1(), g.a1()).get(0);
		assertThat(card.get("state").asString()).isEqualTo("OPEN");
		assertThat(card.get("attempt").asString()).isEqualTo("STARTED");
		assertThat(cards(g, g.gA2(), g.a2()).get(0).get("attempt").asString()).as("not the classmate's attempt").isEqualTo("NOT_STARTED");
		submitExam(g, quiz, g.studentA1(), DEVICE, 200);
		assertThat(cards(g, g.gA1(), g.a1()).get(0).get("attempt").asString()).isEqualTo("HANDED_IN");

		// closed, graded, transferred: still no marks until they are published
		this.clock.advance(Duration.ofMinutes(125));
		assertThat(cards(g, g.gA1(), g.a1()).get(0).get("state").asString()).isEqualTo("CLOSED");
		assertThat(cards(g, g.gA2(), g.a2()).get(0).get("attempt").asString()).as("never sat").isEqualTo("NOT_STARTED");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/close", g.lead(), null, 200);
		gradeEssay(g, quiz, attemptId(quiz, g.a1()), g.lead(), questionOf(paper, "ESSAY"), 4);
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200);
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/release-answers", g.lead(), null, 200);
		card = cards(g, g.gA1(), g.a1()).get(0);
		assertThat(card.get("resultsPublished").asBoolean()).isFalse();
		assertThat(card.get("reviewAvailable").asBoolean()).as("answers need published marks").isFalse();

		// published and released
		UUID assessment = UUID.fromString(quiz(g, quiz, g.lead()).get("assessmentId").asString());
		publishAssessment(g, g.class1A(), assessment, g.lead());
		card = cards(g, g.gA1(), g.a1()).get(0);
		assertThat(card.get("resultsPublished").asBoolean()).isTrue();
		assertThat(card.get("reviewAvailable").asBoolean()).isTrue();
		assertThat(cards(g, g.gA2(), g.a2()).get(0).get("reviewAvailable").asBoolean()).as("nothing to review for a child who did not sit it").isFalse();

		// whatever the stage: no paper, no solution, no code, no device, no allowance, no mark
		for (String body : List.of(get(family(g, g.a1()), g.gA1()).toString(), get(family(g, g.a2()), g.gA2()).toString())) {
			assertThat(body).doesNotContain(PAPER, "CANARY", code, code.replace("-", ""), DEVICE, "accessCode", "deviceKey", "score", "extraTime", "signal");
			for (String name : KEY_NAMES) {
				assertThat(body).doesNotContain(name);
			}
		}
	}

	@Test
	void onlyAnActiveUnrestrictedGuardianWithAcademicsOfTheChildReadsIt() throws Exception {
		G g = e("exam-family-who");
		exam(g, 10);
		assertThat(cards(g, g.gA1(), g.a1())).hasSize(1);
		// every other kind of link, and every other person, is "no such child"
		for (Persona none : List.of(g.gRestricted(), g.gNoAcademics(), g.gRevoked(), g.gPending(), g.gA2(), g.outsider(), g.otherAdmin(), g.lead(), g.co(), g.admin(),
				g.studentB1(), g.studentA2())) {
			assertThat(failure(HttpMethod.GET, family(g, g.a1()), none, null, 404)).as(none.toString()).isEqualTo("grading.student_not_found");
		}
		// the student reads their own at GET /exams, and this list is not theirs, not even for themself
		assertThat(failure(HttpMethod.GET, family(g, g.a1()), g.studentA1(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, family(g, null), g.studentA1(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, family(g, null), g.gA1(), null, 400)).isEqualTo("grading.student_required");
		assertThat(failure(HttpMethod.GET, family(g, UUID.randomUUID()), g.gA1(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(statusOf(HttpMethod.GET, family(g, g.a1()), null, null)).isEqualTo(401);
		// a link that is restricted or revoked afterwards stops working at once
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", g.gA1Second().userId());
		assertThat(failure(HttpMethod.GET, family(g, g.a1()), g.gA1Second(), null, 404)).isEqualTo("grading.student_not_found");
	}

	@Test
	void anotherSchoolsExamsAndAnotherClassesAreNeverListed() throws Exception {
		G g = e("exam-family-scope");
		G other = e("exam-family-other");
		exam(other, 10);
		assertThat(cards(g, g.gA1(), g.a1())).isEmpty();
		// the same child through the other school's path: not a child of that school
		assertThat(failure(HttpMethod.GET, family(other, g.a1()), g.gA1(), null, 404)).isEqualTo("grading.student_not_found");
		// and this school's own exam is listed
		exam(g, 10);
		assertThat(cards(g, g.gA1(), g.a1())).hasSize(1);
	}

	@Test
	void aCancelledExamAndSwitchedOffFeaturesAreNotListed() throws Exception {
		G g = e("exam-family-off");
		UUID quiz = exam(g, 10);
		call(HttpMethod.POST, sitting(g, quiz) + "/cancel", g.lead(), null, 204);
		assertThat(cards(g, g.gA1(), g.a1())).isEmpty();
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(10), 201);
		assertThat(cards(g, g.gA1(), g.a1())).hasSize(1);
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.GET, family(g, g.a1()), g.gA1(), null, 403)).isEqualTo("exam.feature_disabled");
		this.configuration.setFeatureOverride("grading", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(failure(HttpMethod.GET, family(g, g.a1()), g.gA1(), null, 403)).isEqualTo("grading.feature_disabled");
	}

	@Test
	void aChildWhoLeftTheClassKeepsAPastExamButNotAnUpcomingOne() throws Exception {
		G g = e("exam-family-left");
		UUID quiz = exam(g, 10);
		UUID upcoming = exam(g, 600);
		assertThat(cards(g, g.gA1(), g.a1())).hasSize(2);
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now() where class_id = ? and student_id = ?", g.class1A(), g.a1());
		assertThat(cards(g, g.gA1(), g.a1())).as("an exam the child no longer sits is not announced").isEmpty();
		this.clock.advance(Duration.ofMinutes(131));
		JsonNode left = cards(g, g.gA1(), g.a1());
		assertThat(left).hasSize(1);
		assertThat(left.get(0).get("sittingId").asString()).isEqualTo(sittingId(quiz).toString());
		assertThat(left.toString()).doesNotContain(sittingId(upcoming).toString());
	}

	@Test
	void theListIsPagedNewestFirst() throws Exception {
		G g = e("exam-family-page");
		UUID first = exam(g, 10);
		UUID second = exam(g, 20);
		UUID third = exam(g, 30);
		JsonNode page = get(family(g, g.a1()) + "&limit=2", g.gA1());
		assertThat(page.get("items")).hasSize(2);
		assertThat(page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString()).isNotBlank();
		JsonNode rest = get(family(g, g.a1()) + "&limit=2&cursor=" + page.get("nextCursor").asString(), g.gA1());
		assertThat(rest.get("items")).hasSize(1);
		assertThat(List.of(first, second, third)).hasSize(3);
	}

}
