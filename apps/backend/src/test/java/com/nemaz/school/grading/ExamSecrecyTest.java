package com.nemaz.school.grading;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * <b>Answer and paper secrecy of online exams on the running application</b> (M42, D24; the build-time half is
 * {@code QuizSecrecyArchitectureTest}). The solutions carry the quiz canaries and one prompt carries a paper canary. Every response a
 * student or guardian can obtain at every stage is searched for them; the audit log, events, notifications, stored idempotent
 * responses and the application log are searched for them, the students' answers and the access code.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ExamSecrecyTest extends ExamTestSupport {

	private static final String ANSWER = "CANARY-EXAM-ANSWER";

	@Autowired
	List<PersonalDataHook> hooks;

	private final List<String> seen = new ArrayList<>();

	private String raw(HttpMethod method, String url, Persona as, Object body, int... statuses) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isIn((Object[]) box(statuses));
		return response.getContentAsString();
	}

	private static Integer[] box(int[] values) {
		return java.util.Arrays.stream(values).boxed().toArray(Integer[]::new);
	}

	/** No solution, ever; no question text unless the stage is the exam itself. */
	private void clean(String label, String body, boolean paperAllowed) {
		for (String canary : CANARIES) {
			assertThat(body).as(label + " must not contain " + canary).doesNotContain(canary);
		}
		for (String name : KEY_NAMES) {
			assertThat(body).as(label + " must not carry the property " + name).doesNotContain(name);
		}
		if (!paperAllowed) {
			assertThat(body).as(label + " must not contain the paper").doesNotContain(PAPER).doesNotContain("capital of Ethiopia");
		}
		this.seen.add(label);
	}

	/** Everything a student or guardian can ask for that is not the exam's paper itself. */
	private void everyDoor(G g, UUID quiz, String stage, boolean paperAllowed) throws Exception {
		for (Persona who : List.of(g.studentA1(), g.studentA2(), g.studentB1(), g.gA1(), g.gA2(), g.gRestricted())) {
			String who2 = stage + " " + who;
			clean(who2 + " exams", raw(HttpMethod.GET, exams(g), who, null, 200, 404), false);
			clean(who2 + " quizzes", raw(HttpMethod.GET, mine(g) + "?studentId=" + g.a1(), who, null, 200, 404), false);
			clean(who2 + " review", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), who, null, 403, 404), false);
			clean(who2 + " staff quiz", raw(HttpMethod.GET, quizzes(g, g.class1A()) + "/" + quiz, who, null, 403, 404), false);
			clean(who2 + " staff quizzes", raw(HttpMethod.GET, quizzes(g, g.class1A()), who, null, 403, 404), false);
			clean(who2 + " sitting", raw(HttpMethod.GET, sitting(g, quiz), who, null, 403, 404), false);
			clean(who2 + " status", raw(HttpMethod.GET, sitting(g, quiz) + "/status", who, null, 403, 404), false);
			clean(who2 + " grading queue", raw(HttpMethod.GET, sitting(g, quiz) + "/grading-queue", who, null, 403, 404), false);
			clean(who2 + " attempts", raw(HttpMethod.GET, quizzes(g, g.class1A()) + "/" + quiz + "/attempts", who, null, 403, 404), false);
			clean(who2 + " banks", raw(HttpMethod.GET, banks(g), who, null, 403, 404), false);
			// M42 follow-up: the guardian's list of the child's exams and the calendar's exam source carry no paper and no key either
			clean(who2 + " family exams", raw(HttpMethod.GET, exams(g) + "/family?studentId=" + g.a1(), who, null, 200, 400, 404), false);
			clean(who2 + " calendar", raw(HttpMethod.GET, "/api/v1/calendar?from=" + this.clock.instant().minus(Duration.ofDays(1)) + "&to="
					+ this.clock.instant().plus(Duration.ofDays(3)) + "&sources=EXAM_SITTING", who, null, 200, 404), false);
			clean(who2 + " grades", raw(HttpMethod.GET, g.grading() + "/results?studentId=" + g.a1(), who, null, 200, 400, 404), false);
		}
		for (Persona who : List.of(g.gA1(), g.studentB1(), g.studentA2())) {
			// another family and another student never reach A1's attempt, and a guardian never sits the exam
			clean(stage + " " + who + " paper", raw(HttpMethod.POST, examUrl(g, quiz, "paper"), who, map("deviceKey", DEVICE, "page", 0), 404, 409), false);
		}
		assertThat(paperAllowed).isIn(true, false);
	}

	@Test
	void noStudentOrGuardianLearnsASolutionAndNobodyElseSeesThePaperEarly(CapturedOutput output) throws Exception {
		G g = e("exam-secret");
		UUID bank = bank(g, g.lead(), "SCHOOL", null);
		UUID banked = question(g, g.lead(), bank, map("type", "SHORT_TEXT", "prompt", PAPER + " from the bank", "points", 1,
				"explanation", "CANARY-EXPLAIN-SINGLE", "key", map("acceptedAnswers", List.of("CANARY-ACCEPTED-ADAMA"))));
		approve(g, g.lead(), bank, banked, 1, 200);
		UUID quiz = draftExam(g, g.lead());
		call(HttpMethod.POST, compose(g, quiz), g.lead(), map("questionIds", List.of(banked)), 200);
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(10), 201);
		String code = call(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 201).get("code").asString();

		// before the exam opens: no paper for anyone outside its managers
		everyDoor(g, quiz, "before", false);
		clean("start before opening", raw(HttpMethod.POST, examUrl(g, quiz, "start"), g.studentA1(), map("deviceKey", DEVICE, "accessCode", code), 409), false);
		clean("paper before opening", raw(HttpMethod.POST, examUrl(g, quiz, "paper"), g.studentA1(), map("deviceKey", DEVICE, "page", 0), 404), false);
		for (Persona staff : List.of(g.co(), g.mathsTeacher(), g.englishTeacher(), g.assistant(), g.teacherB(), g.otherAdmin())) {
			assertThat(raw(HttpMethod.GET, quizzes(g, g.class1A()) + "/" + quiz, staff, null, 403, 404)).doesNotContain(PAPER).doesNotContain("CANARY");
			assertThat(raw(HttpMethod.GET, quizzes(g, g.class1A()), staff, null, 200, 403, 404)).doesNotContain(quiz.toString());
		}

		// during
		this.clock.advance(Duration.ofMinutes(11));
		clean("the session", raw(HttpMethod.POST, examUrl(g, quiz, "start"), g.studentA1(), map("deviceKey", DEVICE, "accessCode", code), 200), false);
		JsonNode paper = wholePaper(g, quiz, g.studentA1(), DEVICE);
		for (int p = 0; p < 3; p++) {
			String body = raw(HttpMethod.POST, examUrl(g, quiz, "paper"), g.studentA1(), map("deviceKey", DEVICE, "page", p), 200);
			clean("page " + p, body, true);
			for (JsonNode q : this.json.readTree(body).get("questions")) {
				q.get("options").forEach((o) -> assertThat(o.propertyNames()).containsExactlyInAnyOrder("id", "text"));
			}
		}
		Map<UUID, Object> answers = rightAnswers(paper);
		answers.put(questionOf(paper, "ESSAY"), map("text", ANSWER + " about rain"));
		List<Map<String, Object>> entries = answers.entrySet().stream().map((x) -> map("questionId", x.getKey(), "answer", x.getValue())).toList();
		clean("save", raw(HttpMethod.PUT, examUrl(g, quiz, "answers"), g.studentA1(), map("deviceKey", DEVICE, "sequence", 1, "answers", entries), 200), false);
		clean("refused save", raw(HttpMethod.PUT, examUrl(g, quiz, "answers"), g.studentA1(), map("deviceKey", DEVICE, "sequence", 2, "answers",
				List.of(map("questionId", questionOf(paper, "SINGLE_CHOICE"), "answer", map("optionId", ANSWER)))), 400), false);
		signals(g, quiz, g.studentA1(), DEVICE, 204, "FOCUS_LOST");
		everyDoor(g, quiz, "during", true);
		// the classmate's own session shows nothing of A1's answers
		raw(HttpMethod.POST, examUrl(g, quiz, "start"), g.studentA2(), map("deviceKey", OTHER_DEVICE, "accessCode", code), 200);
		for (int p = 0; p < 3; p++) {
			assertThat(raw(HttpMethod.POST, examUrl(g, quiz, "paper"), g.studentA2(), map("deviceKey", OTHER_DEVICE, "page", p), 200)).doesNotContain(ANSWER);
		}
		clean("submit", raw(HttpMethod.POST, examUrl(g, quiz, "submit"), g.studentA1(), map("deviceKey", DEVICE), 200), false);
		clean("paper after submit", raw(HttpMethod.POST, examUrl(g, quiz, "paper"), g.studentA1(), map("deviceKey", DEVICE, "page", 0), 409), false);
		everyDoor(g, quiz, "submitted", false);
		// a copy of one's own data, taken while others may still be sitting the exam, carries no question
		PersonalDataHook grading = this.hooks.stream().filter((h) -> h.module().equals("grading")).findFirst().orElseThrow();
		String export = this.json.writeValueAsString(grading.export(new DataSubject(g.a1())).data());
		clean("export", export, false);
		assertThat(export).contains(ANSWER);

		// closed, graded, not published
		this.clock.advance(Duration.ofMinutes(125));
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/close", g.lead(), null, 200);
		everyDoor(g, quiz, "closed", false);
		gradeEssay(g, quiz, attemptId(quiz, g.a1()), g.lead(), questionOf(paper, "ESSAY"), 4);
		UUID essayOfTwo = questionOf(paper, "ESSAY");
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/results/transfer", g.lead(), null, 200);
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/release-answers", g.lead(), null, 200);
		clean("review before publication", raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 403), false);
		assertThat(essayOfTwo).isNotNull();

		// released and published: now, and only for the child and their guardian
		UUID assessment = UUID.fromString(quiz(g, quiz, g.lead()).get("assessmentId").asString());
		publishAssessment(g, g.class1A(), assessment, g.lead());
		assertThat(raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA1(), null, 200)).contains("CANARY-EXPLAIN-SINGLE").contains(ANSWER);
		assertThat(raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review", g.studentA2(), null, 200)).doesNotContain(ANSWER);
		assertThat(raw(HttpMethod.GET, mine(g) + "/" + quiz + "/review?studentId=" + g.a1(), g.gA2(), null, 404)).doesNotContain("CANARY");
		awaitInbox(g.gA1().userId(), 1);
		settle(g.schoolId());
		assertThat(this.seen).hasSizeGreaterThan(200);

		// where nothing of it may ever be
		String audit = String.join("\n", this.jdbc.queryForList("select action || ' ' || coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, g.schoolId()));
		assertThat(audit).contains("exam.sitting.schedule").contains("exam.attempt.start").contains("exam.compose");
		String events = String.join("\n", this.jdbc.queryForList("select serialized_event from event_publication where event_type like 'com.nemaz.school.grading.%' "
				+ "and position(? in serialized_event) > 0", String.class, g.schoolId().toString()));
		String notes = String.join("\n", this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, g.schoolId()));
		String stored = String.join("\n", this.jdbc.queryForList("select coalesce(response_body::text, '') from idempotency_keys where user_id = ?", String.class, g.leadId()));
		List<String> never = new ArrayList<>(CANARIES);
		never.add(PAPER);
		never.add(ANSWER);
		never.add(code);
		never.add(code.replace("-", ""));
		never.add(DEVICE);
		for (String secret : never) {
			assertThat(audit).as("audit contains " + secret).doesNotContain(secret);
			assertThat(events).as("events contain " + secret).doesNotContain(secret);
			assertThat(notes).as("notifications contain " + secret).doesNotContain(secret);
			assertThat(stored).as("stored responses contain " + secret).doesNotContain(secret);
			assertThat(output.getAll()).as("the log contains " + secret).doesNotContain(secret);
		}
	}

	@Test
	void theAnswersToCreatesCarryNoSolutionSoAStoredResponseNeverHoldsOne() throws Exception {
		G g = e("exam-stored");
		UUID bank = bank(g, g.lead(), "SCHOOL", null);
		var response = perform(HttpMethod.POST, banks(g) + "/" + bank + "/questions", g.lead(), trueFalse("CANARY-CREATE prompt", true)).andReturn().getResponse();
		assertThat(response.getStatus()).isEqualTo(201);
		assertThat(response.getContentAsString()).doesNotContain("CANARY").doesNotContain("key");
	}

	@Test
	void theIdsAStudentSeesSayNothingAboutTheOrderOrPairingTheTeacherTyped() throws Exception {
		G g = e("exam-ids");
		UUID quiz = createQuiz(g, g.lead(), "title", "Ids");
		// typed in the right order, with ids that follow it
		putQuestions(g, quiz, g.lead(), List.of(map("type", "ORDERING", "prompt", "Order", "points", 1,
				"options", List.of(map("id", "o1", "text", "one"), map("id", "o2", "text", "two")), "key", map("order", List.of("o1", "o2")))));
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/open", g.lead(), null, 200);
		JsonNode paper = startOk(g, quiz, g.studentA1());
		List<String> ids = new ArrayList<>();
		paper.get("questions").get(0).get("options").forEach((o) -> ids.add(o.get("id").asString()));
		assertThat(ids).doesNotContain("o1", "o2").allMatch((i) -> i.matches("^x[0-9a-f]{12}$"));
		// and the key followed them: the right order still scores
		save(g, quiz, UUID.fromString(paper.get("attemptId").asString()), g.studentA1(), UUID.randomUUID(), Map.of(questionOf(paper, "ORDERING"),
				map("order", List.of(optionId(paper, "ORDERING", "one"), optionId(paper, "ORDERING", "two")))), 200);
		submit(g, quiz, UUID.fromString(paper.get("attemptId").asString()), g.studentA1(), 200);
		assertThat(dec(attemptsOf(g, quiz, g.lead()).get(0).get("score"))).isEqualByComparingTo("1");
	}

}
