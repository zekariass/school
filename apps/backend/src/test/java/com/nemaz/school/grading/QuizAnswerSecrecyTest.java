package com.nemaz.school.grading;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * <b>Answer secrecy on the running application</b> (M18b, D24; the build-time half is {@code QuizSecrecyArchitectureTest}). The answer
 * keys, the explanations and the accepted texts of the quiz carry canary strings; every response a student or a guardian can obtain
 * at every stage (listing, starting, reading, saving, handing in, closing, grading, publishing, the answers not released, released
 * but the marks not published) is searched for them and for the names of an answer key. Only the released review, after all of its
 * conditions hold, may contain them.
 */
@IntegrationTest
class QuizAnswerSecrecyTest extends QuizTestSupport {

	private String raw(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isEqualTo(status);
		return response.getContentAsString();
	}

	private static void clean(String label, String body) {
		for (String canary : CANARIES) {
			assertThat(body).as(label + " must not contain " + canary).doesNotContain(canary);
		}
		for (String name : KEY_NAMES) {
			assertThat(body).as(label + " must not carry the property " + name).doesNotContain(name);
		}
	}

	@Test
	void noEndpointTellsAStudentOrAGuardianAnAnswerBeforeItIsReleased() throws Exception {
		G g = g("quiz-secret");
		UUID quiz = openQuiz(g, g.lead());
		String list = raw(HttpMethod.GET, mine(g), g.studentA1(), null, 200);
		clean("the list", list);
		String started = raw(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.studentA1(), map("clientOpId", UUID.randomUUID()), 201);
		clean("the paper", started);
		JsonNode paper = this.json.readTree(started);
		UUID attempt = UUID.fromString(paper.get("attemptId").asString());
		// everything of the questions is there for the student to answer, and nothing more
		assertThat(paper.get("questions")).hasSize(8);
		for (JsonNode q : paper.get("questions")) {
			for (JsonNode o : q.get("options")) {
				assertThat(o.propertyNames()).as("an option is an id and a text").containsExactlyInAnyOrder("id", "text");
			}
		}
		UUID op = UUID.randomUUID();
		List<Map<String, Object>> entries = rightAnswers(paper).entrySet().stream().map((e) -> map("questionId", e.getKey(), "answer", e.getValue())).toList();
		String saved = raw(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(), map("clientOpId", op, "answers", entries), 200);
		clean("the answer to a save", saved);
		clean("the answer to a retried save", raw(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(), map("clientOpId", op, "answers", entries), 200));
		String echoed = raw(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.studentA1(), null, 200);
		clean("the attempt with its saved answers", echoed);
		assertThat(this.json.readTree(echoed).get("answers")).hasSize(8);
		clean("the answer to a refused save", raw(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(),
				map("clientOpId", UUID.randomUUID(), "answers", List.of(map("questionId", questionOf(paper, "SINGLE_CHOICE"), "answer", map("optionId", "nope")))), 400));
		clean("the submit", raw(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts/" + attempt + "/submit", g.studentA1(), null, 200));
		clean("the attempt after the submit", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.studentA1(), null, 200));
		clean("the list after the submit", raw(HttpMethod.GET, mine(g), g.studentA1(), null, 200));
		clean("the review while the quiz is open", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403));

		// closed and graded, marks not published yet
		close(g, quiz, g.lead());
		clean("the review of a closed quiz", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403));
		JsonNode detail = get(quizzes(g, g.class1A()) + "/" + quiz + "/attempts/" + attempt, g.lead());
		UUID essay = null;
		for (JsonNode a : detail.get("answers")) {
			if (a.get("type").asString().equals("ESSAY")) {
				essay = UUID.fromString(a.get("questionId").asString());
			}
		}
		gradeEssay(g, quiz, attempt, g.lead(), essay, 5);
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200);
		clean("the attempt once graded", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.studentA1(), null, 200));
		clean("the results of the child before they are published", raw(HttpMethod.GET, g.grading() + "/results", g.studentA1(), null, 200));
		assertThat(this.json.readTree(raw(HttpMethod.GET, g.grading() + "/results", g.studentA1(), null, 200)).get("items")).isEmpty();

		// the marks are published and the answers are not released: the child reads the marks and still no answer
		UUID assessment = UUID.fromString(quiz(g, quiz, g.lead()).get("assessmentId").asString());
		publishAssessment(g, g.class1A(), assessment, g.lead());
		String results = raw(HttpMethod.GET, g.grading() + "/results", g.studentA1(), null, 200);
		clean("the published results", results);
		assertThat(this.json.readTree(results).get("items")).hasSize(1);
		clean("the published results as a guardian", raw(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), g.gA1(), null, 200));
		clean("the quiz list as a guardian", raw(HttpMethod.GET, mine(g) + "?studentId=" + g.a1(), g.gA1(), null, 200));
		clean("the review before release, student", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403));
		clean("the review before release, guardian", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gA1(), null, 403));
		clean("the list with the marks published", raw(HttpMethod.GET, mine(g), g.studentA1(), null, 200));
		assertThat(get(mine(g), g.studentA1()).get("items").get(0).get("reviewAvailable").asBoolean()).isFalse();

		// the staff's endpoints are closed to students and guardians, with no body of use
		String staff = quizzes(g, g.class1A()) + "/" + quiz;
		for (String url : List.of(staff, staff + "/attempts", staff + "/attempts/" + attempt, quizzes(g, g.class1A()))) {
			clean("staff endpoint " + url + " as a student", raw(HttpMethod.GET, url, g.studentA1(), null, 403));
		}
		assertThat(statusOf(HttpMethod.PUT, staff + "/questions", g.studentA1(), map("questions", questions()))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, staff + "/release-answers", g.studentA1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, staff, g.gA1(), null)).isEqualTo(404);

		// only now, released and published, does the review carry the key
		call(HttpMethod.POST, staff + "/release-answers", g.lead(), null, 200);
		String review = raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 200);
		assertThat(review).contains("CANARY-EXPLAIN-SINGLE").contains("CANARY-ACCEPTED-ADAMA");
		assertThat(raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gA1(), null, 200)).contains("correctAnswer");
		clean("the list after release", raw(HttpMethod.GET, mine(g), g.studentA1(), null, 200));
		clean("the attempt after release", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.studentA1(), null, 200));
	}

	@Test
	void releasedByTheClockButNotPublishedIsStillClosedAndNeverMeansNever() throws Exception {
		G g = g("quiz-release");
		// AT_CLOSE: the answers are released when the quiz closes, but the review also needs the marks to be published
		UUID auto = openQuiz(g, g.lead(), "answersRelease", "AT_CLOSE", "title", "At close");
		JsonNode paper = startOk(g, auto, g.studentA1());
		UUID attempt = UUID.fromString(paper.get("attemptId").asString());
		clean("the paper", paper.toString());
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + auto + "/review", g.studentA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		this.clock.advance(Duration.ofHours(3));
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + auto + "/review", g.studentA1(), null, 403)).as("closed and released, marks not published").isEqualTo("quiz.review_unavailable");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + auto + "/results/transfer", g.lead(), null, 200);
		UUID assessment = UUID.fromString(quiz(g, auto, g.lead()).get("assessmentId").asString());
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + auto + "/review", g.studentA1(), null, 403)).as("transferred, not published").isEqualTo("quiz.review_unavailable");
		publishAssessment(g, g.class1A(), assessment, g.lead());
		assertThat(get(mine(g) + "/" + auto + "/review", g.studentA1()).get("attemptId").asString()).isEqualTo(attempt.toString());
		// taking the marks back closes the review again
		call(HttpMethod.POST, g.assessments() + "/" + assessment + "/unpublish", g.admin(), map("reasonCode", "OTHER"), 200);
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + auto + "/review", g.studentA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		this.clock.reset();

		// NEVER: even published and closed, the answers are never shown, and a teacher cannot release them
		UUID never = openQuiz(g, g.lead(), "answersRelease", "NEVER", "title", "Never");
		JsonNode p2 = startOk(g, never, g.studentA2());
		submit(g, never, UUID.fromString(p2.get("attemptId").asString()), g.studentA2(), 200);
		close(g, never, g.lead());
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + never + "/release-answers", g.lead(), null, 409)).isEqualTo("quiz.answers_never_released");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + never + "/results/transfer", g.lead(), null, 200);
		publishAssessment(g, g.class1A(), UUID.fromString(quiz(g, never, g.lead()).get("assessmentId").asString()), g.lead());
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + never + "/review", g.studentA2(), null, 403)).isEqualTo("quiz.review_unavailable");
		// MANUAL cannot be released while the quiz is open
		UUID manual = openQuiz(g, g.lead(), "title", "Manual");
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + manual + "/release-answers", g.lead(), null, 409)).isEqualTo("quiz.not_closed");
	}

}
