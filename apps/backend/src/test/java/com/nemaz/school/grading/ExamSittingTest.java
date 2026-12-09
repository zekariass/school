package com.nemaz.school.grading;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.grading.application.QuizMaintenance;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Online exams (M42): the lifecycle, the paper's confidentiality before it opens, the server's clock, accommodations, one device,
 * the access code, the network allowlist, replays and many students at once.
 */
@IntegrationTest
class ExamSittingTest extends ExamTestSupport {

	@Autowired
	QuizMaintenance maintenance;

	@Test
	void anExamIsScheduledTakenGradedPublishedAndOnlyThenReviewed() throws Exception {
		G g = e("exam-life");
		UUID quiz = draftExam(g, g.lead());
		JsonNode sitting = call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(10), 201);
		assertThat(sitting.get("state").asString()).isEqualTo("SCHEDULED");
		assertThat(sitting.get("singleDevice").asBoolean()).isTrue();
		assertThat(sitting.get("resultsRelease").asString()).isEqualTo("MANUAL");
		assertThat(sitting.get("accessCodeSet").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(10), 409)).isEqualTo("exam.sitting_exists");
		assertThat(failure(HttpMethod.PUT, quizzes(g, g.class1A()) + "/" + quiz + "/questions", g.lead(), map("questions", examQuestions()), 409))
			.as("the questions are frozen").isEqualTo("quiz.not_draft");

		JsonNode card = get(exams(g), g.studentA1()).get("items").get(0);
		assertThat(card.get("state").asString()).isEqualTo("SCHEDULED");
		assertThat(card.get("canStart").asBoolean()).isFalse();
		assertThat(card.get("durationMinutes").asInt()).isEqualTo(30);
		// an exam is not a quiz to its students: the quiz door has nothing of it
		assertThat(get(mine(g), g.studentA1()).get("items")).isEmpty();
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.studentA1(), map("clientOpId", UUID.randomUUID()), 404)).isEqualTo("quiz.not_found");
		assertThat(startExam(g, quiz, g.studentA1(), DEVICE, null, 409).get("code").asString()).isEqualTo("exam.not_open_yet");
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 0, 404).get("code").asString()).isEqualTo("exam.attempt_not_found");

		this.clock.advance(Duration.ofMinutes(11));
		JsonNode session = startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		assertThat(session.get("questionCount").asInt()).isEqualTo(8);
		assertThat(session.get("pageCount").asInt()).isEqualTo(3);
		assertThat(session.get("lastSequence").asInt()).isZero();
		JsonNode first = page(g, quiz, g.studentA1(), DEVICE, 0, 200);
		assertThat(first.get("questions")).hasSize(3);
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 2, 200).get("questions")).hasSize(2);
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 3, 400).get("code").asString()).isEqualTo("exam.page_invalid");
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 0, 200).get("questions")).as("the same order after a reload").isEqualTo(first.get("questions"));

		JsonNode paper = wholePaper(g, quiz, g.studentA1(), DEVICE);
		assertThat(saveExam(g, quiz, g.studentA1(), DEVICE, 1, rightAnswers(paper), 200).get("saved").asInt()).isEqualTo(8);
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 0, 200).get("answers")).hasSize(3);
		JsonNode done = submitExam(g, quiz, g.studentA1(), DEVICE, 200);
		assertThat(done.get("status").asString()).isEqualTo("SUBMITTED");
		assertThat(submitExam(g, quiz, g.studentA1(), DEVICE, 200).get("status").asString()).as("handed in twice").isEqualTo("SUBMITTED");
		assertThat(startExam(g, quiz, g.studentA1(), DEVICE, null, 409).get("code").asString()).as("one attempt").isEqualTo("exam.attempt_closed");
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 0, 409).get("code").asString()).isEqualTo("exam.attempt_closed");
		assertThat(get(exams(g), g.studentA1()).get("items").get(0).get("attempt").asString()).isEqualTo("SUBMITTED");

		// the teacher: live status, grading queue, grades, the gradebook, publication, release, review
		JsonNode status = get(sitting(g, quiz) + "/status", g.lead());
		assertThat(status.get("students")).hasSize(2);
		assertThat(status.get("questionCount").asInt()).isEqualTo(8);
		UUID attempt = attemptId(quiz, g.a1());
		JsonNode queue = get(sitting(g, quiz) + "/grading-queue", g.lead());
		assertThat(queue).hasSize(1);
		assertThat(queue.get(0).get("type").asString()).isEqualTo("ESSAY");
		assertThat(queue.get(0).get("needsGrading").asBoolean()).isTrue();
		assertThat(queue.toString()).doesNotContain("Water evaporates");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/close", g.lead(), null, 200);
		gradeEssay(g, quiz, attempt, g.lead(), UUID.fromString(queue.get(0).get("questionId").asString()), 4);
		assertThat(get(sitting(g, quiz) + "/grading-queue", g.lead())).isEmpty();
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200);
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		UUID assessment = UUID.fromString(sitting.get("assessmentId").asString());
		publishAssessment(g, g.class1A(), assessment, g.lead());
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403)).isEqualTo("quiz.review_unavailable");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/release-answers", g.lead(), null, 200);
		assertThat(dec(get(mine(g) + "/" + quiz + "/review", g.studentA1()).get("score"))).isEqualByComparingTo("19");
		assertThat(failure(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA2(), null, 403)).as("a classmate who did not take it")
			.isEqualTo("quiz.review_unavailable");
		assertThat(failure(HttpMethod.POST, sitting(g, quiz) + "/cancel", g.lead(), null, 409)).isEqualTo("exam.has_attempts");
	}

	@Test
	void untilItOpensThePaperExistsOnlyForTheCreatorTheLeadAndExamManagers() throws Exception {
		G g = e("exam-confidential");
		// the Maths teacher writes and schedules: creator
		UUID quiz = draftExam(g, g.mathsTeacher());
		assertThat(get(quizzes(g, g.class1A()) + "/" + quiz, g.co()).toString()).as("a draft is a draft of the class").contains(PAPER);
		assertThat(failure(HttpMethod.POST, sitting(g, quiz), g.co(), schedule(60), 403)).as("not the creator, not the lead").isEqualTo("exam.not_allowed");
		assertThat(get(sitting(g, quiz) + "/capabilities", g.mathsTeacher()).get("canSchedule").asBoolean()).isTrue();
		assertThat(get(sitting(g, quiz) + "/capabilities", g.co()).get("canSchedule").asBoolean()).isFalse();
		assertThat(get(exams(g) + "/capabilities", g.studentA1()).get("hasExams").asBoolean()).isFalse();
		call(HttpMethod.POST, sitting(g, quiz), g.mathsTeacher(), schedule(60), 201);
		JsonNode scheduled = get(sitting(g, quiz) + "/capabilities", g.lead());
		assertThat(scheduled.get("scheduled").asBoolean()).isTrue();
		assertThat(scheduled.get("canSchedule").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.GET, sitting(g, quiz) + "/capabilities", g.co(), null, 404)).as("hidden like the sitting").isEqualTo("quiz.not_found");
		assertThat(get(exams(g) + "/capabilities", g.studentA1()).get("hasExams").asBoolean()).isTrue();
		assertThat(get(exams(g) + "/capabilities", g.studentA1()).get("questionBanks").asBoolean()).isFalse();
		assertThat(get(exams(g) + "/capabilities", g.lead()).get("questionBanks").asBoolean()).isTrue();
		for (Persona manager : List.of(g.mathsTeacher(), g.lead(), g.admin())) {
			assertThat(get(quizzes(g, g.class1A()) + "/" + quiz, manager).toString()).contains(PAPER);
			get(sitting(g, quiz), manager);
		}
		// the co-teacher grades every subject of the class, and still sees nothing of it
		assertThat(failure(HttpMethod.GET, quizzes(g, g.class1A()) + "/" + quiz, g.co(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.GET, quizzes(g, g.class1A()) + "/" + quiz + "/attempts", g.co(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.GET, sitting(g, quiz), g.co(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(failure(HttpMethod.GET, sitting(g, quiz) + "/status", g.co(), null, 404)).isEqualTo("quiz.not_found");
		UUID question = this.jdbc.queryForObject("select id from quiz_questions where quiz_id = ? and sort_order = 0", UUID.class, quiz);
		assertThat(failure(HttpMethod.GET, quizzes(g, g.class1A()) + "/" + quiz + "/questions/" + question + "/objectives", g.co(), null, 404)).isEqualTo("quiz.not_found");
		assertThat(get(quizzes(g, g.class1A()), g.co()).get("items")).isEmpty();
		assertThat(get(quizzes(g, g.class1A()), g.lead()).get("items")).hasSize(1);
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/close", g.lead(), null, 409)).as("cancel, do not close")
			.isEqualTo("exam.not_open_yet");
		// once it is open the class's graders read it as any quiz
		this.clock.advance(Duration.ofMinutes(61));
		assertThat(get(quizzes(g, g.class1A()) + "/" + quiz, g.co()).toString()).contains(PAPER);
		assertThat(get(quizzes(g, g.class1A()), g.co()).get("items")).hasSize(1);
		// but ending it or releasing its answers stays with those who manage the sitting
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/close", g.co(), null, 403)).isEqualTo("exam.not_allowed");
		assertThat(failure(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/release-answers", g.co(), null, 403)).isEqualTo("exam.not_allowed");
		assertThat(failure(HttpMethod.PUT, sitting(g, quiz), g.mathsTeacher(), schedule(60), 409)).isEqualTo("exam.sitting_started");
	}

	@Test
	void aSittingNobodyStartedCanBeCancelledAndScheduledAgain() throws Exception {
		G g = e("exam-cancel");
		UUID quiz = exam(g, 30);
		JsonNode changed = call(HttpMethod.PUT, sitting(g, quiz), g.lead(), schedule(45, "durationMinutes", 20, "resultsRelease", "AFTER_CLOSE"), 200);
		assertThat(changed.get("durationMinutes").asInt()).isEqualTo(20);
		call(HttpMethod.POST, sitting(g, quiz) + "/cancel", g.lead(), null, 204);
		assertThat(failure(HttpMethod.GET, sitting(g, quiz), g.lead(), null, 404)).isEqualTo("exam.sitting_not_found");
		assertThat(quiz(g, quiz, g.lead()).get("status").asString()).isEqualTo("DRAFT");
		assertThat(get(exams(g), g.studentA1()).get("items")).isEmpty();
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(30), 201);
		assertThat(get(exams(g), g.studentA1()).get("items")).hasSize(1);
		assertThat(failure(HttpMethod.POST, sitting(g, draftExam(g, g.lead())), g.lead(),
				map("opensAt", now().plusSeconds(600).toString(), "closesAt", now().plusSeconds(500).toString(), "durationMinutes", 10), 400))
			.isEqualTo("exam.window_invalid");
		UUID empty = createQuiz(g, g.lead(), "title", "Empty");
		assertThat(failure(HttpMethod.POST, sitting(g, empty), g.lead(), schedule(30), 409)).isEqualTo("quiz.no_questions");
	}

	@Test
	void theServersClockDecidesAndExtraTimeIsTheStudentsOwn() throws Exception {
		G g = e("exam-clock");
		UUID quiz = exam(g, 0, "graceSeconds", 5);
		// 50 % more than 30 minutes for A2, within a window of 120
		JsonNode accommodation = call(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.a2(), g.lead(), map("extraTimePct", 50, "reasonCode", "ACCESS_NEED"), 200);
		assertThat(accommodation.get("extraTimePct").asInt()).isEqualTo(50);
		assertThat(get(sitting(g, quiz) + "/accommodations", g.lead())).hasSize(1);
		assertThat(accommodation.get("canRemove").asBoolean()).isTrue();
		assertThat(failure(HttpMethod.GET, sitting(g, quiz) + "/accommodations", g.co(), null, 403)).as("reasons are for the managers").isEqualTo("exam.not_allowed");
		assertThat(get(exams(g), g.studentA2()).get("items").get(0).get("durationMinutes").asInt()).isEqualTo(45);
		assertThat(get(exams(g), g.studentA2()).toString()).doesNotContain("ACCESS_NEED").doesNotContain("reason");
		assertThat(failure(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.b1(), g.lead(), map("extraTimePct", 10, "reasonCode", "OTHER"), 404))
			.isEqualTo("exam.student_not_in_class");

		JsonNode one = startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		JsonNode two = startExam(g, quiz, g.studentA2(), DEVICE, null, 200);
		assertThat(Duration.between(instant(one, "startedAt"), instant(one, "deadlineAt"))).isEqualTo(Duration.ofMinutes(30));
		assertThat(Duration.between(instant(two, "startedAt"), instant(two, "deadlineAt"))).isEqualTo(Duration.ofMinutes(45));
		JsonNode paper = wholePaper(g, quiz, g.studentA1(), DEVICE);
		UUID tf = questionOf(paper, "TRUE_FALSE");
		saveExam(g, quiz, g.studentA1(), DEVICE, 1, Map.of(tf, map("value", true)), 200);
		this.clock.advance(Duration.ofMinutes(30).plusSeconds(3));
		saveExam(g, quiz, g.studentA1(), DEVICE, 2, Map.of(tf, map("value", false)), 200); // within the grace
		this.clock.advance(Duration.ofSeconds(10));
		assertThat(saveExam(g, quiz, g.studentA1(), DEVICE, 3, Map.of(tf, map("value", true)), 409).get("code").asString()).isEqualTo("exam.attempt_closed");
		assertThat(submitExam(g, quiz, g.studentA1(), DEVICE, 200).get("autoSubmitted").asBoolean()).isTrue();
		assertThat(saveExam(g, quiz, g.studentA1(), DEVICE, 4, Map.of(tf, map("value", true)), 409).get("code").asString()).isEqualTo("exam.attempt_closed");
		assertThat(signalTypes(quiz, g.a1())).containsExactly("LATE_SUBMIT_REFUSED", "LATE_SUBMIT_REFUSED");
		assertThat(this.jdbc.queryForObject("select answer ->> 'value' from quiz_attempt_answers where attempt_id = ? and question_id = ?", String.class,
				attemptId(quiz, g.a1()), tf)).as("only what came in time").isEqualTo("false");
		assertThat(get(sitting(g, quiz) + "/accommodations", g.lead()).get(0).get("canRemove").asBoolean()).isFalse();
		// the accommodated student still has time
		saveExam(g, quiz, g.studentA2(), DEVICE, 1, Map.of(tf, map("value", true)), 200);
		assertThat(failure(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.a2(), g.lead(), map("extraTimePct", 10, "reasonCode", "OTHER"), 409))
			.isEqualTo("exam.accommodation_in_use");
		assertThat(failure(HttpMethod.DELETE, sitting(g, quiz) + "/accommodations/" + g.a2(), g.lead(), null, 409)).isEqualTo("exam.accommodation_in_use");
		call(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.a2(), g.lead(), map("extraTimePct", 100, "reasonCode", "ACCESS_NEED"), 200);
		assertThat(Duration.between(instant(two, "startedAt"), instant(startExam(g, quiz, g.studentA2(), DEVICE, null, 200), "deadlineAt")))
			.isEqualTo(Duration.ofMinutes(60));
		// the sweep ends an attempt nobody touched, at its deadline
		this.clock.advance(Duration.ofMinutes(40));
		this.maintenance.endExpiredAttempts();
		assertThat(this.jdbc.queryForObject("select auto_submitted from quiz_attempts where id = ?", Boolean.class, attemptId(quiz, g.a2()))).isTrue();
	}

	@Test
	void theClosingTimeCutsEveryoneOffAndExtraTimeNeedsAWindowThatCanHoldIt() throws Exception {
		G g = e("exam-window");
		UUID quiz = exam(g, 0, "durationMinutes", 100);
		assertThat(failure(HttpMethod.PUT, sitting(g, quiz) + "/accommodations/" + g.a1(), g.lead(), map("extraTimePct", 50, "reasonCode", "OTHER"), 409))
			.isEqualTo("exam.accommodation_window");
		this.clock.advance(Duration.ofMinutes(100));
		JsonNode late = startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		assertThat(Duration.between(instant(late, "startedAt"), instant(late, "deadlineAt"))).as("never past the closing time").isLessThanOrEqualTo(Duration.ofMinutes(20));
		this.clock.advance(Duration.ofMinutes(21));
		assertThat(startExam(g, quiz, g.studentA2(), DEVICE, null, 409).get("code").asString()).isEqualTo("exam.closed");
		assertThat(failure(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 409)).isEqualTo("exam.closed");
	}

	@Test
	void aSecondDeviceTakesOverAndTheFirstIsRefused() throws Exception {
		G g = e("exam-device");
		UUID quiz = exam(g, 0);
		startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		JsonNode paper = wholePaper(g, quiz, g.studentA1(), DEVICE);
		UUID tf = questionOf(paper, "TRUE_FALSE");
		saveExam(g, quiz, g.studentA1(), DEVICE, 1, Map.of(tf, map("value", true)), 200);
		assertThat(startExam(g, quiz, g.studentA1(), DEVICE, null, 200).get("lastSequence").asInt()).as("a reload is not a device change").isEqualTo(1);
		assertThat(signalTypes(quiz, g.a1())).isEmpty();
		JsonNode moved = startExam(g, quiz, g.studentA1(), OTHER_DEVICE, null, 200);
		assertThat(moved.get("lastSequence").asInt()).isEqualTo(1);
		assertThat(signalTypes(quiz, g.a1())).containsExactly("DEVICE_CHANGED");
		assertThat(page(g, quiz, g.studentA1(), DEVICE, 0, 409).get("code").asString()).isEqualTo("exam.device_changed");
		assertThat(saveExam(g, quiz, g.studentA1(), DEVICE, 2, Map.of(tf, map("value", false)), 409).get("code").asString()).isEqualTo("exam.device_changed");
		assertThat(submitExam(g, quiz, g.studentA1(), DEVICE, 409).get("code").asString()).isEqualTo("exam.device_changed");
		signals(g, quiz, g.studentA1(), DEVICE, 409, "FOCUS_LOST");
		signals(g, quiz, g.studentA1(), OTHER_DEVICE, 204, "FOCUS_LOST", "FOCUS_RETURNED", "OFFLINE", "RECONNECTED");
		// a replayed or reordered save changes nothing
		saveExam(g, quiz, g.studentA1(), OTHER_DEVICE, 5, Map.of(tf, map("value", false)), 200);
		JsonNode replay = saveExam(g, quiz, g.studentA1(), OTHER_DEVICE, 3, Map.of(tf, map("value", true)), 200);
		assertThat(replay.get("replayed").asBoolean()).isTrue();
		assertThat(replay.get("lastSequence").asInt()).isEqualTo(5);
		assertThat(this.jdbc.queryForObject("select answer ->> 'value' from quiz_attempt_answers where attempt_id = ? and question_id = ?", String.class,
				attemptId(quiz, g.a1()), tf)).isEqualTo("false");
		JsonNode status = get(sitting(g, quiz) + "/status", g.lead());
		JsonNode mineRow = null;
		for (JsonNode s : status.get("students")) {
			if (s.get("studentId").asString().equals(g.a1().toString())) {
				mineRow = s;
			}
		}
		assertThat(mineRow.get("state").asString()).isEqualTo("IN_PROGRESS");
		assertThat(mineRow.get("signals").get("deviceChanged").asInt()).isEqualTo(1);
		assertThat(mineRow.get("signals").get("focusLost").asInt()).isEqualTo(1);
		JsonNode timeline = get(sitting(g, quiz) + "/attempts/" + attemptId(quiz, g.a1()) + "/signals", g.lead());
		assertThat(timeline.get("signals")).hasSize(5);
		// signals never change a score: the attempt is graded from its answers as any other (one wrong answer, the rest empty)
		submitExam(g, quiz, g.studentA1(), OTHER_DEVICE, 200);
		assertThat(this.jdbc.queryForObject("select status from quiz_attempts where id = ?", String.class, attemptId(quiz, g.a1()))).isEqualTo("GRADED");
		assertThat(this.jdbc.queryForObject("select score from quiz_attempts where id = ?", java.math.BigDecimal.class, attemptId(quiz, g.a1()))).isEqualByComparingTo("0");
	}

	@Test
	void aRequestThatNamesAnotherAttemptIsRefusedAndWritesNothing() throws Exception {
		G g = e("exam-named-attempt");
		UUID quiz = exam(g, 0, "singleDevice", false);
		UUID first = UUID.fromString(startExam(g, quiz, g.studentA1(), DEVICE, null, 200).get("attemptId").asString());
		UUID tf = questionOf(wholePaper(g, quiz, g.studentA1(), DEVICE), "TRUE_FALSE");
		List<Map<String, Object>> answers = List.of(map("questionId", tf, "answer", map("value", true)));
		Map<String, Object> start = map("deviceKey", DEVICE, "attemptId", first);
		Map<String, Object> save = map("deviceKey", DEVICE, "sequence", 1, "answers", answers, "attemptId", first);
		Map<String, Object> submit = map("deviceKey", DEVICE, "attemptId", first);
		Map<String, Object> signal = map("deviceKey", DEVICE, "signals", List.of(map("type", "FOCUS_LOST")), "attemptId", first);

		// a classmate who has no attempt yet: nothing is started for them either
		assertThat(failure(HttpMethod.POST, examUrl(g, quiz, "start"), g.studentA2(), start, 409)).isEqualTo("exam.attempt_changed");
		assertThat(failure(HttpMethod.PUT, examUrl(g, quiz, "answers"), g.studentA2(), save, 409)).isEqualTo("exam.attempt_changed");
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id = ? and student_id = ?", Integer.class, quiz, g.a2())).isZero();

		// with their own attempt: still nothing of it changes
		startExam(g, quiz, g.studentA2(), OTHER_DEVICE, null, 200);
		assertThat(failure(HttpMethod.POST, examUrl(g, quiz, "start"), g.studentA2(), start, 409)).isEqualTo("exam.attempt_changed");
		assertThat(failure(HttpMethod.PUT, examUrl(g, quiz, "answers"), g.studentA2(), save, 409)).isEqualTo("exam.attempt_changed");
		assertThat(failure(HttpMethod.POST, examUrl(g, quiz, "submit"), g.studentA2(), submit, 409)).isEqualTo("exam.attempt_changed");
		assertThat(failure(HttpMethod.POST, examUrl(g, quiz, "signals"), g.studentA2(), signal, 409)).isEqualTo("exam.attempt_changed");
		UUID second = attemptId(quiz, g.a2());
		assertThat(this.jdbc.queryForObject("select status from quiz_attempts where id = ?", String.class, second)).isEqualTo("IN_PROGRESS");
		assertThat(this.jdbc.queryForObject("select last_save_seq from quiz_attempts where id = ?", Integer.class, second)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempt_answers where attempt_id = ? and answer is not null", Integer.class, second)).isZero();
		assertThat(signalTypes(quiz, g.a2())).isEmpty();

		// the caller's own attempt, named, works
		assertThat(call(HttpMethod.PUT, examUrl(g, quiz, "answers"), g.studentA1(), save, 200).get("saved").asInt()).isEqualTo(1);
		call(HttpMethod.POST, examUrl(g, quiz, "signals"), g.studentA1(), signal, 204);
		assertThat(call(HttpMethod.POST, examUrl(g, quiz, "submit"), g.studentA1(), submit, 200).get("status").asString()).isEqualTo("SUBMITTED");
	}

	@Test
	void theAccessCodeIsNeededToStartAndToMoveAndGuessingIsLimited() throws Exception {
		G g = e("exam-code");
		UUID quiz = exam(g, 0);
		var response = perform(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		String code = this.json.readTree(response.getContentAsString()).get("code").asString();
		assertThat(code).matches("^[A-Z2-9]{4}-[A-Z2-9]{4}$");
		assertThat(this.jdbc.queryForObject("select access_code_hash from exam_sittings where id = ?", String.class, sittingId(quiz))).doesNotContain(code.replace("-", ""));
		assertThat(get(sitting(g, quiz), g.lead()).toString()).doesNotContain(code);
		assertThat(get(exams(g), g.studentA1()).get("items").get(0).get("accessCodeRequired").asBoolean()).isTrue();
		assertThat(startExam(g, quiz, g.studentA1(), DEVICE, null, 403).get("code").asString()).isEqualTo("exam.access_code_invalid");
		assertThat(startExam(g, quiz, g.studentA1(), DEVICE, "WRONG-ONE", 403).get("code").asString()).isEqualTo("exam.access_code_invalid");
		startExam(g, quiz, g.studentA1(), DEVICE, " " + code.toLowerCase().replace("-", " ") + " ", 200);
		startExam(g, quiz, g.studentA1(), DEVICE, null, 200);
		assertThat(startExam(g, quiz, g.studentA1(), OTHER_DEVICE, null, 403).get("code").asString()).as("moving needs the code").isEqualTo("exam.access_code_invalid");
		startExam(g, quiz, g.studentA1(), OTHER_DEVICE, code, 200);
		for (int i = 0; i < 10; i++) {
			startExam(g, quiz, g.studentA2(), DEVICE, "AAAA-AAA" + (i % 9), 403);
		}
		assertThat(startExam(g, quiz, g.studentA2(), DEVICE, code, 429).get("code").asString()).isEqualTo("exam.access_code_rate_limited");
		call(HttpMethod.DELETE, sitting(g, quiz) + "/access-code", g.lead(), null, 204);
		startExam(g, quiz, g.studentA2(), DEVICE, null, 200);
	}

	@Test
	void theNetworkAllowlistIsCheckedOnEveryReadOfThePaperAndEveryWrite() throws Exception {
		G g = e("exam-network");
		UUID quiz = draftExam(g, g.lead());
		for (String bad : List.of("not-an-address", "10.20.0.0/4", "10.20.0.1/16", "0.0.0.0/0", "::/0", "::ffff:10.0.0.1/24", "10.0.0.0/33", "school.example.org")) {
			assertThat(failure(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(0, "allowedNetworks", List.of(bad)), 400)).as(bad).isEqualTo("exam.network_invalid");
		}
		JsonNode sitting = call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(0, "allowedNetworks", List.of("10.20.0.0/16", "2001:db8:1::/48", "192.0.2.7")), 201);
		assertThat(sitting.get("allowedNetworks")).hasSize(3);
		Map<String, Object> start = map("deviceKey", DEVICE);
		String url = examUrl(g, quiz, "start");
		assertThat(from("172.16.0.9", HttpMethod.POST, url, g.studentA1(), start, 403)).isEqualTo("exam.network_not_allowed");
		assertThat(from("2001:db8:2::1", HttpMethod.POST, url, g.studentA1(), start, 403)).isEqualTo("exam.network_not_allowed");
		from("10.20.5.9", HttpMethod.POST, url, g.studentA1(), start, 200);
		from("192.0.2.7", HttpMethod.POST, url, g.studentA1(), start, 200);
		from("2001:db8:1:ff::5", HttpMethod.POST, url, g.studentA1(), start, 200);
		assertThat(from(ClientAddress.random(), HttpMethod.POST, examUrl(g, quiz, "paper"), g.studentA1(), map("deviceKey", DEVICE, "page", 0), 403)).isNotEmpty();
		UUID question = this.jdbc.queryForObject("select id from quiz_questions where quiz_id = ? and question_type = 'TRUE_FALSE'", UUID.class, quiz);
		assertThat(from("172.16.0.9", HttpMethod.PUT, examUrl(g, quiz, "answers"), g.studentA1(),
				map("deviceKey", DEVICE, "sequence", 1, "answers", List.of(map("questionId", question, "answer", map("value", true)))), 403))
			.isEqualTo("exam.network_not_allowed");
		assertThat(from("172.16.0.9", HttpMethod.POST, examUrl(g, quiz, "submit"), g.studentA1(), map("deviceKey", DEVICE), 403)).isEqualTo("exam.network_not_allowed");
	}

	/** The error code (or the body) of a call that seems to come from {@code ip}. */
	private String from(String ip, HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = this.mvc.perform(request(method, url).contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body))
			.with(as.bearer())
			.with(ClientAddress.from(ip))).andReturn().getResponse();
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
		return (status >= 400) ? this.json.readTree(response.getContentAsString()).get("code").asString() : response.getContentAsString();
	}

	@Test
	void onlyTheStudentsOfTheClassSitItAndTheSwitchesAreChecked() throws Exception {
		G g = e("exam-who");
		UUID quiz = exam(g, 0);
		for (Persona nobody : List.of(g.studentB1(), g.gA1(), g.lead(), g.admin(), g.otherAdmin(), g.outsider())) {
			assertThat(startExam(g, quiz, nobody, DEVICE, null, 404).get("code").asString()).isEqualTo("exam.sitting_not_found");
		}
		assertThat(get(exams(g), g.studentB1()).get("items")).isEmpty();
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(startExam(g, quiz, g.studentA1(), DEVICE, null, 403).get("code").asString()).isEqualTo("exam.feature_disabled");
		assertThat(failure(HttpMethod.GET, sitting(g, quiz), g.lead(), null, 403)).isEqualTo("exam.feature_disabled");
		assertThat(get(sitting(g, quiz) + "/capabilities", g.lead()).get("enabled").asBoolean()).isFalse();
		JsonNode off = get(exams(g) + "/capabilities", g.studentA1());
		assertThat(off.get("enabled").asBoolean() || off.get("hasExams").asBoolean()).isFalse();
		// off means off: the quiz door does not become a way around the exam's rules
		assertThat(failure(HttpMethod.POST, mine(g) + "/" + quiz + "/attempts", g.studentA1(), map("clientOpId", UUID.randomUUID()), 404)).isEqualTo("quiz.not_found");
	}

	@Test
	void aWholeClassStartsAtOnceAndAReconnectStormMakesOneAttemptEach() throws Exception {
		G g = e("exam-storm");
		List<Persona> students = new ArrayList<>(List.of(g.studentA1(), g.studentA2()));
		for (int i = 0; i < 30; i++) {
			UUID student = this.personas.newStudent(g.schoolId(), "Storm " + i);
			this.personas.addStudentToClass(g.schoolId(), g.class1A(), student);
			students.add(this.personas.personaFor("exam-storm-" + i, student));
		}
		UUID quiz = exam(g, 0);
		String url = examUrl(g, quiz, "start");
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Callable<Integer>> calls = new ArrayList<>();
			for (Persona student : students) {
				for (int i = 0; i < 3; i++) {
					calls.add(() -> {
						go.await();
						return statusOf(HttpMethod.POST, url, student, map("deviceKey", DEVICE));
					});
				}
			}
			List<Future<Integer>> results = new ArrayList<>();
			calls.forEach((c) -> results.add(pool.submit(c)));
			go.countDown();
			Set<Integer> statuses = new LinkedHashSet<>();
			for (Future<Integer> result : results) {
				statuses.add(result.get());
			}
			assertThat(statuses).containsExactly(200);
		}
		finally {
			pool.shutdown();
		}
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempts where quiz_id = ?", Integer.class, quiz)).isEqualTo(students.size());
		assertThat(this.jdbc.queryForObject("select count(*) from quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id where t.quiz_id = ?", Integer.class, quiz))
			.isZero();
	}

	private static java.time.Instant instant(JsonNode node, String field) {
		return java.time.Instant.parse(node.get(field).asString());
	}

}
