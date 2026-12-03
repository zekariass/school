package com.nemaz.school.grading;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.Persona;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

/**
 * Quizzes for the tests of M18b: a school with grading on ({@link GradingTestSupport}) and a quiz of every question type whose
 * answer keys, explanations and accepted texts carry canary strings, so a test can prove that none of them reaches a student.
 */
abstract class QuizTestSupport extends GradingTestSupport {

	/** Strings that exist only in answer keys and explanations: they must never appear in a response to a student. */
	protected static final List<String> CANARIES = List.of("CANARY-EXPLAIN-SINGLE", "CANARY-EXPLAIN-MULTI", "CANARY-EXPLAIN-ESSAY", "CANARY-ACCEPTED-ADAMA");

	/** Property names of an answer key: none may appear in a response to a student before release. */
	protected static final List<String> KEY_NAMES = List.of("correctAnswer", "explanation", "acceptedAnswers", "isCorrect", "pointsAwarded", "tolerance",
			"caseSensitive", "\"key\"", "gradedByTeacher", "needsGrading");

	protected String quizzes(G g, UUID classId) {
		return g.cls(classId) + "/quizzes";
	}

	protected String mine(G g) {
		return g.base() + "/quizzes";
	}

	/** The body of a quiz of Maths, Term 1, weight 50, 30 minutes, 2 attempts; fields can be replaced through {@code extra}. */
	protected Map<String, Object> quizBody(G g, Object... extra) {
		Map<String, Object> body = map("title", "Maths quiz", "subjectId", g.maths(), "academicPeriodId", g.period1(), "weight", 50, "timeLimitMinutes", 30,
				"attemptsAllowed", 2, "scoringPolicy", "BEST", "answersRelease", "MANUAL");
		body.put("closesAt", this.clock.instant().plus(Duration.ofHours(2)).toString());
		for (int i = 0; i < extra.length; i += 2) {
			if (extra[i + 1] == null) {
				body.remove((String) extra[i]);
			}
			else {
				body.put((String) extra[i], extra[i + 1]);
			}
		}
		return body;
	}

	protected UUID createQuiz(G g, Persona by, Object... extra) throws Exception {
		return id(call(HttpMethod.POST, quizzes(g, g.class1A()), by, quizBody(g, extra), 201));
	}

	/** Option ids: a, b, c for the single choice; p, q, r, s for the multiple choice; l1, l2 and r1, r2, r3 for the matching; x, y, z for the ordering. */
	protected List<Map<String, Object>> questions() {
		List<Map<String, Object>> list = new ArrayList<>();
		list.add(map("type", "SINGLE_CHOICE", "prompt", "Which city is the capital of Ethiopia?", "points", 2, "explanation", "CANARY-EXPLAIN-SINGLE",
				"options", options("a", "Addis Ababa", "b", "Nairobi", "c", "Cairo"), "key", map("optionId", "a")));
		list.add(map("type", "MULTI_CHOICE", "prompt", "Which of these are prime numbers?", "points", 2, "explanation", "CANARY-EXPLAIN-MULTI",
				"options", options("p", "Two", "q", "Four", "r", "Seven", "s", "Nine"), "key", map("optionIds", List.of("p", "r"))));
		list.add(map("type", "TRUE_FALSE", "prompt", "Water boils at one hundred degrees Celsius at sea level.", "points", 1, "key", map("value", true)));
		list.add(map("type", "SHORT_TEXT", "prompt", "Name the second city of Ethiopia by size.", "points", 2,
				"key", map("acceptedAnswers", List.of("Nazret", "Adama", "CANARY-ACCEPTED-ADAMA"), "caseSensitive", false)));
		list.add(map("type", "NUMERIC", "prompt", "How many centimetres are in 42.5 millimetres?", "points", 2, "key", map("number", 4.25, "tolerance", 0.01)));
		list.add(map("type", "ESSAY", "prompt", "Describe the water cycle.", "points", 5, "explanation", "CANARY-EXPLAIN-ESSAY"));
		list.add(map("type", "MATCHING", "prompt", "Match each animal to its sound.", "points", 3, "options", options("l1", "Cow", "l2", "Cat"),
				"targets", options("r1", "Meow", "r2", "Moo", "r3", "Bark"), "key", map("pairs", List.of(map("leftId", "l1", "rightId", "r2"), map("leftId", "l2", "rightId", "r1")))));
		list.add(map("type", "ORDERING", "prompt", "Put the numbers in increasing order.", "points", 3, "options", options("x", "Ten", "y", "Twenty", "z", "Thirty"),
				"key", map("order", List.of("x", "y", "z"))));
		return list;
	}

	protected static final int TOTAL_POINTS = 20;

	private static List<Map<String, Object>> options(String... idsAndTexts) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (int i = 0; i < idsAndTexts.length; i += 2) {
			out.add(map("id", idsAndTexts[i], "text", idsAndTexts[i + 1]));
		}
		return out;
	}

	protected JsonNode putQuestions(G g, UUID quizId, Persona by, List<Map<String, Object>> questions) throws Exception {
		return call(HttpMethod.PUT, quizzes(g, g.class1A()) + "/" + quizId + "/questions", by, map("questions", questions), 200);
	}

	/** A quiz with the eight questions, given to the students; returns its id. */
	protected UUID openQuiz(G g, Persona by, Object... extra) throws Exception {
		UUID quiz = createQuiz(g, by, extra);
		putQuestions(g, quiz, by, questions());
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/open", by, null, 200);
		return quiz;
	}

	protected JsonNode quiz(G g, UUID quizId, Persona by) throws Exception {
		return get(quizzes(g, g.class1A()) + "/" + quizId, by);
	}

	/** The id of the question with this type (the first of that type). */
	protected static UUID questionOf(JsonNode paperOrDetail, String type) {
		for (JsonNode q : paperOrDetail.get("questions")) {
			if (type.equals(q.get("type").asString())) {
				return UUID.fromString(q.get("id").asString());
			}
		}
		throw new AssertionError("no question of type " + type);
	}

	/** The id a student sees for the option with this text: ids are given at opening and say nothing about the teacher's own. */
	protected static String optionId(JsonNode paper, String type, String text) {
		return idByText(paper, type, "options", text);
	}

	protected static String targetId(JsonNode paper, String type, String text) {
		return idByText(paper, type, "targets", text);
	}

	private static String idByText(JsonNode paper, String type, String list, String text) {
		for (JsonNode q : paper.get("questions")) {
			if (type.equals(q.get("type").asString())) {
				for (JsonNode o : q.get(list)) {
					if (text.equals(o.get("text").asString())) {
						return o.get("id").asString();
					}
				}
			}
		}
		throw new AssertionError("no " + list + " " + text + " of type " + type);
	}

	protected JsonNode start(G g, UUID quizId, Persona student, UUID op, int status) throws Exception {
		return call(HttpMethod.POST, mine(g) + "/" + quizId + "/attempts", student, map("clientOpId", op), status);
	}

	protected JsonNode startOk(G g, UUID quizId, Persona student) throws Exception {
		return start(g, quizId, student, UUID.randomUUID(), 201);
	}

	protected JsonNode save(G g, UUID quizId, UUID attemptId, Persona student, UUID op, Map<UUID, Object> answers, int status) throws Exception {
		List<Map<String, Object>> entries = new ArrayList<>();
		answers.forEach((q, a) -> entries.add(map("questionId", q, "answer", a)));
		return call(HttpMethod.PUT, mine(g) + "/" + quizId + "/attempts/" + attemptId + "/answers", student, map("clientOpId", op, "answers", entries), status);
	}

	protected JsonNode submit(G g, UUID quizId, UUID attemptId, Persona student, int status) throws Exception {
		return call(HttpMethod.POST, mine(g) + "/" + quizId + "/attempts/" + attemptId + "/submit", student, null, status);
	}

	protected JsonNode attempt(G g, UUID quizId, UUID attemptId, Persona student) throws Exception {
		return get(mine(g) + "/" + quizId + "/attempts/" + attemptId, student);
	}

	/** The answers of a student who gets everything right but the essay, which is answered with text. */
	protected Map<UUID, Object> rightAnswers(JsonNode paper) {
		Map<UUID, Object> answers = new LinkedHashMap<>();
		answers.put(questionOf(paper, "SINGLE_CHOICE"), map("optionId", optionId(paper, "SINGLE_CHOICE", "Addis Ababa")));
		answers.put(questionOf(paper, "MULTI_CHOICE"),
				map("optionIds", List.of(optionId(paper, "MULTI_CHOICE", "Seven"), optionId(paper, "MULTI_CHOICE", "Two"))));
		answers.put(questionOf(paper, "TRUE_FALSE"), map("value", true));
		answers.put(questionOf(paper, "SHORT_TEXT"), map("text", "  nazret "));
		answers.put(questionOf(paper, "NUMERIC"), map("number", 4.255));
		answers.put(questionOf(paper, "ESSAY"), map("text", "Water evaporates, condenses into clouds and falls as rain."));
		answers.put(questionOf(paper, "MATCHING"),
				map("pairs", List.of(map("leftId", optionId(paper, "MATCHING", "Cat"), "rightId", targetId(paper, "MATCHING", "Meow")),
						map("leftId", optionId(paper, "MATCHING", "Cow"), "rightId", targetId(paper, "MATCHING", "Moo")))));
		answers.put(questionOf(paper, "ORDERING"), map("order", List.of(optionId(paper, "ORDERING", "Ten"), optionId(paper, "ORDERING", "Twenty"),
				optionId(paper, "ORDERING", "Thirty"))));
		return answers;
	}

	protected JsonNode attemptsOf(G g, UUID quizId, Persona by) throws Exception {
		return get(quizzes(g, g.class1A()) + "/" + quizId + "/attempts", by);
	}

	protected JsonNode gradeEssay(G g, UUID quizId, UUID attemptId, Persona by, UUID essay, double points) throws Exception {
		JsonNode detail = get(quizzes(g, g.class1A()) + "/" + quizId + "/attempts/" + attemptId, by);
		int version = detail.get("attempt").get("version").asInt();
		return call(HttpMethod.PUT, quizzes(g, g.class1A()) + "/" + quizId + "/attempts/" + attemptId + "/grades", by,
				map("expectedVersion", version, "grades", List.of(map("questionId", essay, "pointsAwarded", points, "feedback", "CANARY-TEACHER-FEEDBACK"))), 200);
	}

	protected JsonNode close(G g, UUID quizId, Persona by) throws Exception {
		return call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quizId + "/close", by, null, 200);
	}

	protected Instant now() {
		return this.clock.instant();
	}

}
