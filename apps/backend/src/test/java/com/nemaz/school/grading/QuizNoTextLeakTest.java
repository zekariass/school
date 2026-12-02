package com.nemaz.school.grading;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizModels.QuizGradeRequest;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionRequest;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionsRequest;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswerEntry;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSaveRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Children's data and exam secrecy: what a student wrote (an essay, a short answer), what a teacher wrote about it, and the
 * answer keys exist in the quiz tables and in the responses to the people allowed to read them, and nowhere else: not in the audit
 * log, the stored events, the notifications or the application log, whatever happened (taken, refused, closed, graded, published).
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class QuizNoTextLeakTest extends QuizTestSupport {

	private static final List<String> LEAKS = List.of("CANARY-ESSAY-TEXT", "CANARY-SHORT-ANSWER", "CANARY-TEACHER-FEEDBACK", "CANARY-EXPLAIN-SINGLE", "CANARY-EXPLAIN-MULTI",
			"CANARY-EXPLAIN-ESSAY", "CANARY-ACCEPTED-ADAMA");

	@Test
	void answersKeysAndGradesAreNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		G g = g("quiz-leak");
		UUID quiz = openQuiz(g, g.lead());
		JsonNode paper = startOk(g, quiz, g.studentA1());
		UUID attempt = UUID.fromString(paper.get("attemptId").asString());
		Map<UUID, Object> answers = rightAnswers(paper);
		answers.put(questionOf(paper, "ESSAY"), map("text", "CANARY-ESSAY-TEXT about rain"));
		answers.put(questionOf(paper, "SHORT_TEXT"), map("text", "CANARY-SHORT-ANSWER"));
		save(g, quiz, attempt, g.studentA1(), UUID.randomUUID(), answers, 200);
		// a refused save is not echoed anywhere either
		save(g, quiz, attempt, g.studentA1(), UUID.randomUUID(), Map.of(questionOf(paper, "SINGLE_CHOICE"), map("optionId", "CANARY-ESSAY-TEXT")), 400);
		submit(g, quiz, attempt, g.studentA1(), 200);
		close(g, quiz, g.lead());
		UUID essay = questionOf(paper, "ESSAY");
		gradeEssay(g, quiz, attempt, g.lead(), essay, 4);
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200);
		UUID assessment = UUID.fromString(quiz(g, quiz, g.lead()).get("assessmentId").asString());
		publishAssessment(g, g.class1A(), assessment, g.lead());
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/release-answers", g.lead(), null, 200);
		assertThat(get(mine(g) + "/" + quiz + "/review", g.studentA1()).toString()).contains("CANARY-ESSAY-TEXT");
		awaitInbox(g.gA1().userId(), 1);
		settle(g.schoolId());

		// sanity: the canaries do exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempt_answers where school_id = ? and answer::text like '%CANARY-ESSAY-TEXT%'", Integer.class, g.schoolId())).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempt_answers where school_id = ? and feedback like '%CANARY-TEACHER-FEEDBACK%'", Integer.class, g.schoolId())).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_questions where school_id = ? and explanation like '%CANARY-EXPLAIN%'", Integer.class, g.schoolId())).isEqualTo(3);

		String audit = String.join("\n", this.jdbc.queryForList("select action || ' ' || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, g.schoolId()));
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'quiz.%'", Integer.class, g.schoolId())).isGreaterThan(8);
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication where event_type like 'com.nemaz.school.grading.%'", String.class));
		String notes = String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, g.schoolId()));
		for (String leak : LEAKS) {
			assertThat(audit).as("audit contains " + leak).doesNotContain(leak);
			assertThat(events).as("events contain " + leak).doesNotContain(leak);
			assertThat(notes).as("notifications contain " + leak).doesNotContain(leak);
			assertThat(output.getAll()).as("log contains " + leak).doesNotContain(leak);
		}
	}

	@Test
	void theRequestAndViewRecordsDoNotPrintTheirContent() {
		PaperAnswer answer = new PaperAnswer(null, null, null, "CANARY-ESSAY-TEXT", null, null, null);
		assertThat(answer.toString()).doesNotContain("CANARY");
		assertThat(new PaperAnswerEntry(UUID.randomUUID(), answer).toString()).doesNotContain("CANARY");
		assertThat(new PaperSaveRequest(UUID.randomUUID(), List.of(new PaperAnswerEntry(UUID.randomUUID(), answer))).toString()).doesNotContain("CANARY");
		QuizAnswerKey key = new QuizAnswerKey(null, null, null, List.of("CANARY-ACCEPTED-ADAMA"), false, null, null, null, null);
		assertThat(key.toString()).doesNotContain("CANARY");
		QuizQuestionRequest question = new QuizQuestionRequest(null, com.nemaz.school.grading.application.QuizModels.QuestionType.SHORT_TEXT, "CANARY-PROMPT", null, null, key,
				java.math.BigDecimal.ONE, "CANARY-EXPLAIN-SINGLE");
		assertThat(question.toString()).doesNotContain("CANARY");
		assertThat(new QuizQuestionsRequest(List.of(question)).toString()).doesNotContain("CANARY");
		assertThat(new QuizGradeRequest(List.of(new com.nemaz.school.grading.application.QuizModels.QuizGradeEntry(UUID.randomUUID(), java.math.BigDecimal.ONE,
				"CANARY-TEACHER-FEEDBACK")), 1).toString()).doesNotContain("CANARY");
	}

}
