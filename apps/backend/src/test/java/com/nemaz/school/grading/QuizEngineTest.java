package com.nemaz.school.grading;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.grading.application.QuizMaintenance;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The quiz engine end to end (M18b): writing a quiz, giving it to the students, taking it, grading it by machine and by hand,
 * carrying the scores into the gradebook, publishing them and the released review; plus the subject limits, the limit of attempts,
 * the server's clock and the sweep job. Answer secrecy has its own test ({@link QuizAnswerSecrecyTest}).
 */
@IntegrationTest
class QuizEngineTest extends QuizTestSupport {

	@Autowired
	QuizMaintenance maintenance;

	@Autowired
	javax.sql.DataSource dataSource;

	@Test
	void aQuizGoesFromDraftToPublishedMarksAndTheReleasedReview() throws Exception {
		G g = g("quiz-life");
		JsonNode draft = call(HttpMethod.POST, quizzes(g, g.class1A()), g.lead(), quizBody(g), 201);
		UUID quiz = id(draft);
		assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
		assertThat(draft.get("assessmentStatus").asString()).isEqualTo("DRAFT");
		assertThat(draft.get("timeZone").asString()).isNotBlank();
		UUID assessment = UUID.fromString(draft.get("assessmentId").asString());

		// a draft does not exist for the students
		assertThat(get(mine(g), g.studentA1()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.studentA1(), map("clientOpId", UUID.randomUUID()), 404)).isEqualTo("quiz.not_found");
		// nothing to give yet
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/open", g.mathsTeacher(), null, 409)).isEqualTo("quiz.no_questions");

		JsonNode written = putQuestions(g, quiz, g.mathsTeacher(), questions());
		assertThat(written.get("questions")).hasSize(8);
		assertThat(dec(written.get("totalPoints"))).isEqualByComparingTo(String.valueOf(TOTAL_POINTS));
		JsonNode opened = call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/open", g.mathsTeacher(), null, 200);
		assertThat(opened.get("status").asString()).isEqualTo("PUBLISHED");
		assertThat(opened.get("assessmentStatus").asString()).isEqualTo("OPEN");
		// the teacher can still run a quiz that is being taken, although its gradebook column takes no marks by hand yet
		assertThat(opened.get("canWrite").asBoolean()).isTrue();
		assertThat(get(g.assessments() + "/" + assessment + "/results", g.lead()).get("canWrite").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.PUT, quizzes(g, g.class1A()) + "/" + quiz + "/questions", g.lead(), map("questions", questions()), 409)).isEqualTo("quiz.not_draft");
		JsonNode assessmentView = get(g.assessments() + "/" + assessment, g.lead());
		assertThat(dec(assessmentView.get("maxScore"))).isEqualByComparingTo("20");
		assertThat(assessmentView.get("assessmentType").asString()).isEqualTo("QUIZ");
		// the gradebook column cannot take marks while the quiz is taken
		assertThat(failure(HttpMethod.PUT, g.assessments() + "/" + assessment + "/results", g.lead(), map("entries", List.of(mark(g.a1(), 5))), 409))
			.isEqualTo("grading.assessment_not_gradable");

		// the student takes it
		JsonNode card = get(mine(g), g.studentA1()).get("items").get(0);
		assertThat(card.get("state").asString()).isEqualTo("OPEN");
		assertThat(card.get("canStart").asBoolean()).isTrue();
		JsonNode paper = startOk(g, quiz, g.studentA1());
		UUID attempt = id2(paper);
		assertThat(paper.get("status").asString()).isEqualTo("IN_PROGRESS");
		assertThat(paper.get("questions")).hasSize(8);
		assertThat(paper.get("deadlineAt")).isNotNull();
		JsonNode saved = save(g, quiz, attempt, g.studentA1(), UUID.randomUUID(), rightAnswers(paper), 200);
		assertThat(saved.get("saved").asInt()).isEqualTo(8);
		assertThat(attempt(g, quiz, attempt, g.studentA1()).get("answers")).hasSize(8);
		JsonNode submitted = submit(g, quiz, attempt, g.studentA1(), 200);
		assertThat(submitted.get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(submitted.get("questions")).isEmpty();

		// the machine graded all but the essay
		JsonNode list = attemptsOf(g, quiz, g.lead());
		assertThat(list).hasSize(1);
		assertThat(list.get(0).get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(list.get(0).get("pendingGrading").asInt()).isEqualTo(1);
		JsonNode detail = get(quizzes(g, g.class1A()) + "/" + quiz + "/attempts/" + attempt, g.lead());
		int right = 0;
		UUID essay = null;
		for (JsonNode a : detail.get("answers")) {
			if (a.get("type").asString().equals("ESSAY")) {
				essay = UUID.fromString(a.get("questionId").asString());
				assertThat(a.get("needsGrading").asBoolean()).isTrue();
			}
			else {
				assertThat(a.get("isCorrect").asBoolean()).as(a.get("type").asString()).isTrue();
				right++;
			}
		}
		assertThat(right).isEqualTo(7);

		// marks are not told to anybody before the teacher publishes them
		assertThat(get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 409)).isEqualTo("quiz.not_closed");
		close(g, quiz, g.lead());
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 409)).isEqualTo("quiz.grading_incomplete");

		JsonNode graded = gradeEssay(g, quiz, attempt, g.mathsTeacher(), essay, 4);
		assertThat(graded.get("attempt").get("status").asString()).isEqualTo("GRADED");
		assertThat(dec(graded.get("attempt").get("score"))).isEqualByComparingTo("19");
		JsonNode transfer = call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.mathsTeacher(), null, 200);
		assertThat(transfer.get("saved").asInt()).isEqualTo(1);
		assertThat(transfer.get("assessmentStatus").asString()).isEqualTo("GRADING");
		JsonNode result = resultOf(g, g.class1A(), assessment, g.a1(), g.lead());
		assertThat(dec(result.get("score"))).isEqualByComparingTo("19");
		assertThat(result.get("status").asString()).isEqualTo("DRAFT");
		// the teacher can still adjust the grid; running the transfer again changes nothing
		assertThat(call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200).get("unchanged").asInt()).isEqualTo(1);

		// before the teacher publishes the assessment the family reads nothing, and the review is closed
		assertThat(get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		publishAssessment(g, g.class1A(), assessment, g.lead());
		JsonNode items = get(g.grading() + "/results", g.studentA1()).get("items");
		assertThat(items).hasSize(1);
		assertThat(items.get(0).get("assessmentType").asString()).isEqualTo("QUIZ");
		assertThat(dec(items.get(0).get("score"))).isEqualByComparingTo("19");
		assertThat(get(g.grading() + "/results?studentId=" + g.a1(), g.gA1()).get("items")).hasSize(1);
		// marks are published, answers are not released yet
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/release-answers", g.lead(), null, 200);

		JsonNode review = get(mine(g) + "/" + quiz + "/review", g.studentA1());
		assertThat(dec(review.get("score"))).isEqualByComparingTo("19");
		assertThat(review.get("questions")).hasSize(8);
		JsonNode first = review.get("questions").get(0);
		assertThat(first.get("correctAnswer")).isNotNull();
		boolean sawExplanation = false;
		for (JsonNode q : review.get("questions")) {
			sawExplanation |= "CANARY-EXPLAIN-SINGLE".equals(q.path("explanation").asString());
		}
		assertThat(sawExplanation).isTrue();
		assertThat(get(mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gA1()).get("questions")).hasSize(8);
		// the people who may not read the child's marks may not read the review either
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gRestricted(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gNoAcademics(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gRevoked(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gA2(), null, 404)).isEqualTo("grading.student_not_found");
		// a classmate who never took it has nothing to review
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA2(), null, 403)).isEqualTo("quiz.review_unavailable");
		// a published quiz takes no more grades
		assertThat(failure(HttpMethod.PUT, quizzes(g, g.class1A()) + "/" + quiz + "/attempts/" + attempt + "/grades", g.lead(),
				map("expectedVersion", 99, "grades", List.of(map("questionId", essay, "pointsAwarded", 1))), 409)).isEqualTo("grading.assessment_published");
	}

	/** The id of an attempt paper (its field is attemptId). */
	private static UUID id2(JsonNode paper) {
		return UUID.fromString(paper.get("attemptId").asString());
	}

	@Test
	void subjectLimitsAndWhoMayWriteAQuiz() throws Exception {
		G g = g("quiz-subjects");
		UUID quiz = createQuiz(g, g.mathsTeacher());
		String base = quizzes(g, g.class1A());
		// the English teacher neither writes nor reads a Maths quiz
		assertThat(failure(HttpMethod.POST, base, g.englishTeacher(), quizBody(g), 403)).isEqualTo("grading.subject_not_allowed");
		assertThat(failure(HttpMethod.GET, base + "/" + quiz, g.englishTeacher(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(get(base, g.englishTeacher()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.PUT, base + "/" + quiz + "/questions", g.englishTeacher(), map("questions", questions()), 404)).isEqualTo("quiz.not_found");
		// the lead, the co-teacher and the Maths teacher do
		assertThat(get(base, g.lead()).get("items")).hasSize(1);
		assertThat(statusOf(HttpMethod.GET, base + "/" + quiz, g.co(), null)).isEqualTo(200);
		assertThat(statusOf(HttpMethod.PUT, base + "/" + quiz + "/questions", g.co(), map("questions", questions()))).isEqualTo(200);
		// an English quiz of the English teacher is invisible to the Maths teacher
		UUID english = id(call(HttpMethod.POST, base, g.englishTeacher(), quizBody(g, "subjectId", g.english()), 201));
		assertThat(failure(HttpMethod.GET, base + "/" + english, g.mathsTeacher(), null, 404)).isEqualTo("quiz.not_found");
		// people who may not grade the class
		assertThat(failure(HttpMethod.GET, base, g.assistant(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.POST, base, g.studentA1(), quizBody(g), 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, base + "/" + quiz, g.studentA1(), null, 403)).isEqualTo("grading.not_allowed");
		assertThat(failure(HttpMethod.GET, base, g.teacherB(), null, 404)).isEqualTo("class.not_found");
		assertThat(failure(HttpMethod.GET, base, g.otherAdmin(), null, 404)).isEqualTo("school.not_found");
		assertThat(failure(HttpMethod.GET, base, g.outsider(), null, 404)).isEqualTo("school.not_found");
		assertThat(failure(HttpMethod.GET, base, g.gA1(), null, 404)).as("a guardian is not staff").isEqualTo("school.not_found");
		// a quiz id of another class is not found through this class
		assertThat(failure(HttpMethod.GET, quizzes(g, g.class1B()) + "/" + quiz, g.teacherB(), null, 404)).isEqualTo("quiz.not_found");
		// the quiz has its assessment: it cannot be changed or deleted on its own
		UUID assessment = UUID.fromString(get(base + "/" + quiz, g.lead()).get("assessmentId").asString());
		assertThat(failure(HttpMethod.PATCH, g.assessments() + "/" + assessment, g.lead(), map("maxScore", 50), 409)).isEqualTo("grading.quiz_assessment_fixed");
		assertThat(failure(HttpMethod.DELETE, g.assessments() + "/" + assessment, g.lead(), null, 409)).isEqualTo("grading.quiz_assessment_fixed");
		assertThat(statusOf(HttpMethod.PATCH, g.assessments() + "/" + assessment, g.lead(), map("title", "Renamed"))).isEqualTo(200);
		assertThat(failure(HttpMethod.POST, g.assessments(), g.lead(), map("assessmentType", "QUIZ", "title", "x", "maxScore", 10), 400)).isEqualTo("grading.type_not_supported");
		// deleting the quiz removes its assessment
		call(HttpMethod.DELETE, base + "/" + quiz, g.lead(), null, 204);
		assertThat(this.jdbc.queryForObject("select count(*) from assessments where id = ?", Integer.class, assessment)).isZero();
	}

	@Test
	void questionsAreCheckedAgainstTheirType() throws Exception {
		G g = g("quiz-validate");
		UUID quiz = createQuiz(g, g.lead());
		String url = quizzes(g, g.class1A()) + "/" + quiz + "/questions";
		Map<String, Object> bad = map("type", "SINGLE_CHOICE", "prompt", "Pick one", "points", 1, "options",
				List.of(map("id", "a", "text", "A"), map("id", "b", "text", "B")), "key", map("optionId", "zzz"));
		assertThat(failure(HttpMethod.PUT, url, g.lead(), map("questions", List.of(bad)), 400)).isEqualTo("quiz.key_invalid");
		Map<String, Object> noOptions = map("type", "SINGLE_CHOICE", "prompt", "Pick one", "points", 1, "key", map("optionId", "a"));
		assertThat(failure(HttpMethod.PUT, url, g.lead(), map("questions", List.of(noOptions)), 400)).isEqualTo("quiz.question_invalid");
		Map<String, Object> essayWithKey = map("type", "ESSAY", "prompt", "Write", "points", 1, "key", map("value", true));
		assertThat(failure(HttpMethod.PUT, url, g.lead(), map("questions", List.of(essayWithKey)), 400)).isEqualTo("quiz.key_invalid");
		// an id of a question that is not this quiz's
		Map<String, Object> foreign = map("id", UUID.randomUUID(), "type", "TRUE_FALSE", "prompt", "Yes?", "points", 1, "key", map("value", true));
		assertThat(failure(HttpMethod.PUT, url, g.lead(), map("questions", List.of(foreign)), 400)).isEqualTo("quiz.question_invalid");
		// ids keep a question; the rest go
		JsonNode two = putQuestions(g, quiz, g.lead(), questions().subList(0, 2));
		UUID keep = UUID.fromString(two.get("questions").get(1).get("id").asString());
		Map<String, Object> kept = map("id", keep, "type", "TRUE_FALSE", "prompt", "Still here?", "points", 1, "key", map("value", false));
		JsonNode now = putQuestions(g, quiz, g.lead(), List.of(kept));
		assertThat(now.get("questions")).hasSize(1);
		assertThat(now.get("questions").get(0).get("id").asString()).isEqualTo(keep.toString());
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_questions where quiz_id = ?", Integer.class, quiz)).isEqualTo(1);
		// window
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()), g.lead(),
				quizBody(g, "opensAt", now().plus(Duration.ofHours(3)).toString()), 400)).isEqualTo("quiz.window_invalid");
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()), g.lead(), quizBody(g, "subjectId", g.maths(), "academicPeriodId", UUID.randomUUID()), 400))
			.isEqualTo("grading.period_invalid");
	}

	@Test
	void anAttemptIsIdempotentAndTheNumberOfAttemptsIsLimited() throws Exception {
		G g = g("quiz-attempts");
		UUID quiz = openQuiz(g, g.lead(), "attemptsAllowed", 2);
		UUID op = UUID.randomUUID();
		JsonNode first = start(g, quiz, g.studentA1(), op, 201);
		UUID attempt = id2(first);
		// the same operation, or another start while one is running, returns the same attempt
		assertThat(id2(start(g, quiz, g.studentA1(), op, 201))).isEqualTo(attempt);
		assertThat(id2(start(g, quiz, g.studentA1(), UUID.randomUUID(), 201))).isEqualTo(attempt);
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id = ?", Integer.class, quiz)).isEqualTo(1);
		// a retried save changes nothing
		UUID saveOp = UUID.randomUUID();
		Map<UUID, Object> answers = Map.of(questionOf(first, "SINGLE_CHOICE"), map("optionId", optionId(first, "SINGLE_CHOICE", "Nairobi")));
		assertThat(save(g, quiz, attempt, g.studentA1(), saveOp, answers, 200).get("replayed").asBoolean()).isFalse();
		JsonNode replay = save(g, quiz, attempt, g.studentA1(), saveOp, answers, 200);
		assertThat(replay.get("replayed").asBoolean()).isTrue();
		assertThat(replay.get("saved").asInt()).isZero();
		// an answer that does not fit its question, and a question of another quiz
		assertThat(failure(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(),
				map("clientOpId", UUID.randomUUID(), "answers", List.of(map("questionId", questionOf(first, "SINGLE_CHOICE"), "answer", map("optionId", "zzz")))), 400))
			.isEqualTo("quiz.answer_invalid");
		assertThat(failure(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(),
				map("clientOpId", UUID.randomUUID(), "answers", List.of(map("questionId", UUID.randomUUID(), "answer", map("value", true)))), 400))
			.isEqualTo("quiz.question_invalid");
		// an empty answer clears
		save(g, quiz, attempt, g.studentA1(), UUID.randomUUID(), Map.of(questionOf(first, "SINGLE_CHOICE"), map()), 200);
		assertThat(attempt(g, quiz, attempt, g.studentA1()).get("answers")).isEmpty();
		// handed in twice is the same answer
		submit(g, quiz, attempt, g.studentA1(), 200);
		assertThat(submit(g, quiz, attempt, g.studentA1(), 200).get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(failure(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(),
				map("clientOpId", UUID.randomUUID(), "answers", List.of(map("questionId", questionOf(first, "SINGLE_CHOICE"), "answer", map("optionId", "a")))), 409))
			.isEqualTo("quiz.attempt_closed");
		// the start request of the first attempt, sent again after it was handed in, still returns that attempt
		assertThat(id2(start(g, quiz, g.studentA1(), op, 201))).isEqualTo(attempt);
		// second attempt, then none left
		JsonNode second = start(g, quiz, g.studentA1(), UUID.randomUUID(), 201);
		assertThat(second.get("attemptNumber").asInt()).isEqualTo(2);
		submit(g, quiz, id2(second), g.studentA1(), 200);
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.studentA1(), map("clientOpId", UUID.randomUUID()), 409)).isEqualTo("quiz.attempts_exhausted");
		assertThat(get(mine(g), g.studentA1()).get("items").get(0).get("attemptsUsed").asInt()).isEqualTo(2);
		assertThat(get(mine(g), g.studentA1()).get("items").get(0).get("canStart").asBoolean()).isFalse();
		// nobody else reaches the attempt: not a classmate, not a pupil of another class, not the staff through the student's door
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.studentA2(), null, 404)).isEqualTo("quiz.attempt_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.studentB1(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts/" + attempt + "/submit", g.studentA2(), null, 404)).isEqualTo("quiz.attempt_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/attempts/" + attempt, g.lead(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.gA1(), map("clientOpId", UUID.randomUUID()), 404)).as("a guardian never answers for the child")
			.isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.otherAdmin(), map("clientOpId", UUID.randomUUID()), 404)).isEqualTo("quiz.not_found");
	}

	@Test
	void theServersClockDecidesWhenAnAttemptEnds() throws Exception {
		G g = g("quiz-clock");
		UUID quiz = openQuiz(g, g.lead(), "timeLimitMinutes", 10);
		JsonNode paper = startOk(g, quiz, g.studentA1());
		UUID attempt = id2(paper);
		UUID single = questionOf(paper, "SINGLE_CHOICE");
		UUID tf = questionOf(paper, "TRUE_FALSE");
		save(g, quiz, attempt, g.studentA1(), UUID.randomUUID(), Map.of(single, map("optionId", optionId(paper, "SINGLE_CHOICE", "Addis Ababa"))), 200);
		// a little late, within the grace for the network: accepted
		this.clock.advance(Duration.ofMinutes(10).plusSeconds(3));
		save(g, quiz, attempt, g.studentA1(), UUID.randomUUID(), Map.of(tf, map("value", true)), 200);
		// later: refused, and the attempt has ended with what was saved
		this.clock.advance(Duration.ofSeconds(10));
		assertThat(failure(HttpMethod.PUT, mine(g) + "/" + quiz + "/attempts/" + attempt + "/answers", g.studentA1(),
				map("clientOpId", UUID.randomUUID(), "answers", List.of(map("questionId", questionOf(paper, "NUMERIC"), "answer", map("number", 4.25)))), 409))
			.isEqualTo("quiz.attempt_closed");
		JsonNode after = attempt(g, quiz, attempt, g.studentA1());
		assertThat(after.get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(after.get("autoSubmitted").asBoolean()).isTrue();
		assertThat(after.get("questions")).isEmpty();
		JsonNode detail = get(quizzes(g, g.class1A()) + "/" + quiz + "/attempts/" + attempt, g.lead());
		int right = 0;
		for (JsonNode a : detail.get("answers")) {
			if (a.path("isCorrect").asBoolean(false)) {
				right++;
			}
			if (a.get("type").asString().equals("NUMERIC")) {
				assertThat(a.get("answer")).as("the late answer was not kept").isNull();
			}
		}
		assertThat(right).as("the two answers saved in time were graded").isEqualTo(2);
		// the stored end is the deadline, not the moment the server noticed
		Instant stamp = this.jdbc.queryForObject("select submitted_at from quiz_attempts where id = ?", java.sql.Timestamp.class, attempt).toInstant();
		Instant deadline = this.jdbc.queryForObject("select deadline_at from quiz_attempts where id = ?", java.sql.Timestamp.class, attempt).toInstant();
		assertThat(stamp).isEqualTo(deadline);
		// a late submit is refused as well
		UUID second = openQuiz(g, g.lead(), "timeLimitMinutes", 10, "title", "Second");
		UUID lateAttempt = id2(startOk(g, second, g.studentA1()));
		this.clock.advance(Duration.ofMinutes(11));
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + second + "/attempts/" + lateAttempt + "/submit", g.studentA1(), null, 409)).isEqualTo("quiz.attempt_closed");
		assertThat(attempt(g, second, lateAttempt, g.studentA1()).get("status").asString()).isEqualTo("SUBMITTED");
	}

	@Test
	void theWindowOfTheQuizIsKept() throws Exception {
		G g = g("quiz-window");
		UUID later = openQuiz(g, g.lead(), "opensAt", now().plus(Duration.ofHours(1)).toString(), "closesAt", now().plus(Duration.ofHours(2)).toString());
		JsonNode card = get(mine(g), g.studentA1()).get("items").get(0);
		assertThat(card.get("state").asString()).isEqualTo("NOT_OPEN");
		assertThat(card.get("canStart").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + later + "/attempts", g.studentA1(), map("clientOpId", UUID.randomUUID()), 409)).isEqualTo("quiz.not_open_yet");
		this.clock.advance(Duration.ofMinutes(61));
		UUID attempt = id2(startOk(g, later, g.studentA1()));
		// the deadline is the end of the window when that comes before the time limit
		JsonNode paper = attempt(g, later, attempt, g.studentA1());
		assertThat(Instant.parse(paper.get("deadlineAt").asString())).isBefore(now().plus(Duration.ofMinutes(61)));
		this.clock.advance(Duration.ofHours(2));
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + later + "/attempts", g.studentB1(), map("clientOpId", UUID.randomUUID()), 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + later + "/attempts", g.studentA2(), map("clientOpId", UUID.randomUUID()), 409)).isEqualTo("quiz.closed");
		assertThat(attempt(g, later, attempt, g.studentA1()).get("status").asString()).isEqualTo("SUBMITTED");
		// an opening in the past is refused, and a window that is over cannot be opened
		UUID over = createQuiz(g, g.lead(), "closesAt", now().minus(Duration.ofHours(1)).toString());
		putQuestions(g, over, g.lead(), questions());
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + over + "/open", g.lead(), null, 409)).isEqualTo("quiz.window_over");
	}

	@Test
	void closingEndsRunningAttemptsAndTheSweepEndsForgottenOnes() throws Exception {
		G g = g("quiz-sweep");
		UUID quiz = openQuiz(g, g.lead(), "timeLimitMinutes", 5, "closesAt", null);
		UUID a1 = id2(startOk(g, quiz, g.studentA1()));
		UUID a2 = id2(startOk(g, quiz, g.studentA2()));
		save(g, quiz, a1, g.studentA1(), UUID.randomUUID(), Map.of(questionOf(attempt(g, quiz, a1, g.studentA1()), "TRUE_FALSE"), map("value", true)), 200);
		// nobody touches the attempts: the job ends the one whose time is over
		this.clock.advance(Duration.ofMinutes(6));
		this.maintenance.endExpiredAttempts();
		assertThat(this.jdbc.queryForObject("select status from quiz_attempts where id = ?", String.class, a1)).isEqualTo("GRADED");
		assertThat(this.jdbc.queryForObject("select status from quiz_attempts where id = ?", String.class, a2)).isEqualTo("GRADED");
		assertThat(this.jdbc.queryForObject("select auto_submitted from quiz_attempts where id = ?", Boolean.class, a1)).isTrue();
		// the quiz has no closing time: a teacher closes it, and the column opens for marks
		assertThat(get(g.assessments() + "/" + quiz(g, quiz, g.lead()).get("assessmentId").asString(), g.lead()).get("status").asString()).isEqualTo("OPEN");
		JsonNode closed = close(g, quiz, g.lead());
		assertThat(closed.get("closed").asBoolean()).isTrue();
		assertThat(closed.get("assessmentStatus").asString()).isEqualTo("GRADING");
		assertThat(close(g, quiz, g.lead()).get("closed").asBoolean()).as("closing again is harmless").isTrue();
		// closing with an attempt running ends it at once
		UUID second = openQuiz(g, g.lead(), "closesAt", null, "title", "Open ended");
		UUID running = id2(startOk(g, second, g.studentA1()));
		close(g, second, g.lead());
		assertThat(this.jdbc.queryForObject("select status from quiz_attempts where id = ?", String.class, running)).isEqualTo("GRADED");
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + second + "/attempts", g.studentA2(), map("clientOpId", UUID.randomUUID()), 409)).isEqualTo("quiz.closed");
		// a quiz that was never opened cannot be closed
		UUID draft = createQuiz(g, g.lead());
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + draft + "/close", g.lead(), null, 409)).isEqualTo("quiz.not_open");
	}

	@Test
	void theBestOfSeveralAttemptsCountsAndAManualGradeNeedsTheCurrentVersion() throws Exception {
		G g = g("quiz-policy");
		UUID quiz = openQuiz(g, g.lead(), "attemptsAllowed", 2, "scoringPolicy", "BEST");
		JsonNode p1 = startOk(g, quiz, g.studentA1());
		save(g, quiz, id2(p1), g.studentA1(), UUID.randomUUID(), rightAnswers(p1), 200);
		submit(g, quiz, id2(p1), g.studentA1(), 200);
		JsonNode p2 = startOk(g, quiz, g.studentA1());
		UUID tf = questionOf(p2, "TRUE_FALSE");
		save(g, quiz, id2(p2), g.studentA1(), UUID.randomUUID(), Map.of(tf, map("value", false)), 200);
		submit(g, quiz, id2(p2), g.studentA1(), 200);
		String base = quizzes(g, g.class1A()) + "/" + quiz;
		// grading an attempt in progress is refused
		UUID p3Quiz = openQuiz(g, g.lead(), "title", "Another");
		UUID running = id2(startOk(g, p3Quiz, g.studentA2()));
		assertThat(failure(HttpMethod.PUT, quizzes(g, g.class1A()) + "/" + p3Quiz + "/attempts/" + running + "/grades", g.lead(),
				map("expectedVersion", 0, "grades", List.of(map("questionId", UUID.randomUUID(), "pointsAwarded", 1))), 409)).isEqualTo("quiz.attempt_in_progress");
		// points beyond the question's, a stale version
		JsonNode detail = get(base + "/attempts/" + id2(p1), g.lead());
		UUID essay = null;
		for (JsonNode a : detail.get("answers")) {
			if (a.get("type").asString().equals("ESSAY")) {
				essay = UUID.fromString(a.get("questionId").asString());
			}
		}
		int version = detail.get("attempt").get("version").asInt();
		assertThat(failure(HttpMethod.PUT, base + "/attempts/" + id2(p1) + "/grades", g.lead(),
				map("expectedVersion", version, "grades", List.of(map("questionId", essay, "pointsAwarded", 5.5))), 400)).isEqualTo("quiz.points_out_of_range");
		assertThat(failure(HttpMethod.PUT, base + "/attempts/" + id2(p1) + "/grades", g.lead(),
				map("expectedVersion", version + 7, "grades", List.of(map("questionId", essay, "pointsAwarded", 3))), 409)).isEqualTo("quiz.attempt_changed");
		// the English teacher cannot grade a Maths quiz
		assertThat(failure(HttpMethod.PUT, base + "/attempts/" + id2(p1) + "/grades", g.englishTeacher(),
				map("expectedVersion", version, "grades", List.of(map("questionId", essay, "pointsAwarded", 3))), 404)).isEqualTo("quiz.not_found");
		gradeEssay(g, quiz, id2(p1), g.lead(), essay, 3);
		UUID essay2 = null;
		for (JsonNode a : get(base + "/attempts/" + id2(p2), g.lead()).get("answers")) {
			if (a.get("type").asString().equals("ESSAY")) {
				essay2 = UUID.fromString(a.get("questionId").asString());
			}
		}
		assertThat(get(base + "/attempts/" + id2(p2), g.lead()).get("attempt").get("status").asString()).as("an unanswered essay needs no teacher").isEqualTo("GRADED");
		close(g, quiz, g.lead());
		call(HttpMethod.POST, base + "/results/transfer", g.lead(), null, 200);
		UUID assessment = UUID.fromString(quiz(g, quiz, g.lead()).get("assessmentId").asString());
		// attempt 1: 2+2+1+2+2+3+3+3 = 18; attempt 2: nothing but a wrong answer = 0. BEST counts 18
		assertThat(dec(resultOf(g, g.class1A(), assessment, g.a1(), g.lead()).get("score"))).isEqualByComparingTo("18");
		assertThat(essay2).isNotNull();
	}

	@Test
	void guardiansSeeOnlyQuizzesWhoseMarksArePublishedAndOnlyOfTheirOwnChild() throws Exception {
		G g = g("quiz-guardian");
		UUID quiz = openQuiz(g, g.lead());
		JsonNode paper = startOk(g, quiz, g.studentA1());
		submit(g, quiz, id2(paper), g.studentA1(), 200);
		// the student sees the quiz; the guardian sees nothing until the marks are published
		assertThat(get(mine(g), g.studentA1()).get("items")).hasSize(1);
		assertThat(get(mine(g) + "?studentId=" + g.a1(), g.gA1()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.GET, mine(g) + "?studentId=" + g.a1(), g.gRestricted(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "?studentId=" + g.a1(), g.gA2(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, mine(g) + "?studentId=" + g.a1(), g.otherAdmin(), null, 404)).isEqualTo("grading.student_not_found");
		assertThat(failure(HttpMethod.GET, mine(g), g.gA1(), null, 400)).isEqualTo("grading.student_required");
		close(g, quiz, g.lead());
		UUID essay = null;
		for (JsonNode a : get(quizzes(g, g.class1A()) + "/" + quiz + "/attempts/" + id2(paper), g.lead()).get("answers")) {
			if (a.get("type").asString().equals("ESSAY")) {
				essay = UUID.fromString(a.get("questionId").asString());
			}
		}
		assertThat(essay).isNotNull();
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200);
		UUID assessment = UUID.fromString(quiz(g, quiz, g.lead()).get("assessmentId").asString());
		publishAssessment(g, g.class1A(), assessment, g.lead());
		JsonNode cards = get(mine(g) + "?studentId=" + g.a1(), g.gA1()).get("items");
		assertThat(cards).hasSize(1);
		assertThat(cards.get(0).get("resultsPublished").asBoolean()).isTrue();
		assertThat(cards.get(0).get("reviewAvailable").asBoolean()).isFalse();
		assertThat(cards.get(0).get("canStart").asBoolean()).as("a guardian never starts").isFalse();
	}

	@Test
	void studentsOfAnotherSchoolOrAnotherClassDoNotSeeTheQuiz() throws Exception {
		G g = g("quiz-isolation");
		UUID quiz = openQuiz(g, g.lead());
		assertThat(get(mine(g), g.studentB1()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentB1(), null, 403)).isEqualTo("quiz.review_unavailable");
		G other = g("quiz-isolation-2");
		assertThat(failure(HttpMethod.POST, other.base() + "/quizzes/" + quiz + "/attempts", other.studentA1(), map("clientOpId", UUID.randomUUID()), 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.GET, quizzes(other, other.class1A()) + "/" + quiz, other.lead(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.GET, mine(g), other.studentA1(), null, 400)).as("a student of another school").isEqualTo("grading.student_required");
	}

	@Test
	void aQuizOfAnotherSchoolIsNeverLockedByAGraderOfThisOne() throws Exception {
		G g = g("quiz-lock-scope");
		UUID quiz = createQuiz(g, g.lead());
		G other = g("quiz-lock-scope-2");
		java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
		try (java.sql.Connection holder = this.dataSource.getConnection()) {
			// somebody holds the quiz row for update ...
			holder.setAutoCommit(false);
			try (java.sql.PreparedStatement lock = holder.prepareStatement("select id from quizzes where id = ? for update")) {
				lock.setObject(1, quiz);
				lock.executeQuery().close();
			}
			// ... a grader of another school asking for it is told it does not exist at once, without waiting for the row
			java.util.concurrent.Future<String> answer = executor.submit(() -> failure(HttpMethod.PUT, quizzes(other, other.class1A()) + "/" + quiz + "/questions",
					other.lead(), map("questions", questions()), 404));
			try {
				assertThat(answer.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("quiz.not_found");
			}
			finally {
				holder.rollback();
			}
		}
		finally {
			executor.shutdown();
		}
	}

}
