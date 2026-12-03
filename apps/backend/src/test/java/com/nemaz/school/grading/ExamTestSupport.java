package com.nemaz.school.grading;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

/**
 * A school with grading and exams switched on ({@link GradingTestSupport}), a quiz of every question type scheduled as an online
 * exam, and question banks. The canaries of {@link QuizTestSupport} are the solutions here too; {@code CANARY-PAPER} marks a prompt
 * that nobody outside the exam's managers may see before it opens.
 */
abstract class ExamTestSupport extends QuizTestSupport {

	protected static final String PAPER = "CANARY-PAPER";

	protected static final String DEVICE = "device-key-of-the-first-tablet-0001";

	protected static final String OTHER_DEVICE = "device-key-of-a-second-tablet-0002";

	protected G e(String label) throws Exception {
		G g = g(label);
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), true, null, this.personas.platformAdmin().userId());
		return g;
	}

	/** The eight questions, the first prompt carrying the paper canary. */
	protected List<Map<String, Object>> examQuestions() {
		List<Map<String, Object>> list = new ArrayList<>(questions());
		Map<String, Object> first = new LinkedHashMap<>(list.getFirst());
		first.put("prompt", PAPER + " Which city is the capital of Ethiopia?");
		list.set(0, first);
		return list;
	}

	/** A DRAFT quiz of 1A (Maths) with the eight questions. */
	protected UUID draftExam(G g, Persona by) throws Exception {
		UUID quiz = createQuiz(g, by, "title", "Maths exam", "closesAt", null, "timeLimitMinutes", null, "attemptsAllowed", null);
		putQuestions(g, quiz, by, examQuestions());
		return quiz;
	}

	protected String sitting(G g, UUID quizId) {
		return quizzes(g, g.class1A()) + "/" + quizId + "/sitting";
	}

	/** A schedule opening {@code opensInMinutes} from now for two hours, 30 minutes per student, one page of three questions. */
	protected Map<String, Object> schedule(int opensInMinutes, Object... extra) {
		Map<String, Object> body = map("opensAt", this.clock.instant().plus(Duration.ofMinutes(opensInMinutes)).toString(), "closesAt",
				this.clock.instant().plus(Duration.ofMinutes(opensInMinutes + 120L)).toString(), "durationMinutes", 30, "questionsPerPage", 3);
		for (int i = 0; i < extra.length; i += 2) {
			body.put((String) extra[i], extra[i + 1]);
		}
		return body;
	}

	/** An exam of 1A scheduled by the lead; returns the quiz id. */
	protected UUID exam(G g, int opensInMinutes, Object... extra) throws Exception {
		UUID quiz = draftExam(g, g.lead());
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(opensInMinutes, extra), 201);
		return quiz;
	}

	protected UUID sittingId(UUID quizId) {
		return this.jdbc.queryForObject("select id from exam_sittings where quiz_id = ? and status = 'SCHEDULED'", UUID.class, quizId);
	}

	protected String exams(G g) {
		return g.base() + "/exams";
	}

	protected String examUrl(G g, UUID quizId, String action) {
		return exams(g) + "/" + sittingId(quizId) + "/" + action;
	}

	protected JsonNode startExam(G g, UUID quizId, Persona student, String device, String code, int status) throws Exception {
		Map<String, Object> body = map("deviceKey", device);
		if (code != null) {
			body.put("accessCode", code);
		}
		return call(HttpMethod.POST, examUrl(g, quizId, "start"), student, body, status);
	}

	protected JsonNode page(G g, UUID quizId, Persona student, String device, int page, int status) throws Exception {
		return call(HttpMethod.POST, examUrl(g, quizId, "paper"), student, map("deviceKey", device, "page", page), status);
	}

	/** The whole paper, page by page, as {@code {"questions": [...]}} so the quiz helpers read it. */
	protected JsonNode wholePaper(G g, UUID quizId, Persona student, String device) throws Exception {
		JsonNode first = page(g, quizId, student, device, 0, 200);
		List<Object> questions = new ArrayList<>();
		for (int i = 0; i < first.get("pageCount").asInt(); i++) {
			JsonNode p = (i == 0) ? first : page(g, quizId, student, device, i, 200);
			p.get("questions").forEach(questions::add);
		}
		return this.json.valueToTree(Map.of("questions", questions));
	}

	protected JsonNode saveExam(G g, UUID quizId, Persona student, String device, int sequence, Map<UUID, Object> answers, int status) throws Exception {
		List<Map<String, Object>> entries = new ArrayList<>();
		answers.forEach((q, a) -> entries.add(map("questionId", q, "answer", a)));
		return call(HttpMethod.PUT, examUrl(g, quizId, "answers"), student, map("deviceKey", device, "sequence", sequence, "answers", entries), status);
	}

	protected JsonNode submitExam(G g, UUID quizId, Persona student, String device, int status) throws Exception {
		return call(HttpMethod.POST, examUrl(g, quizId, "submit"), student, map("deviceKey", device), status);
	}

	protected void signals(G g, UUID quizId, Persona student, String device, int status, String... types) throws Exception {
		List<Map<String, Object>> list = new ArrayList<>();
		for (String type : types) {
			list.add(map("type", type, "clientTime", this.clock.instant().toString()));
		}
		call(HttpMethod.POST, examUrl(g, quizId, "signals"), student, map("deviceKey", device, "signals", list), status);
	}

	protected List<String> signalTypes(UUID quizId, UUID student) {
		return this.jdbc.queryForList("""
				select e.event_type from quiz_attempt_events e join quiz_attempts t on t.id = e.attempt_id
				where t.quiz_id = ? and t.student_id = ? order by e.id""", String.class, quizId, student);
	}

	protected UUID attemptId(UUID quizId, UUID student) {
		return this.jdbc.queryForObject("select id from quiz_attempts where quiz_id = ? and student_id = ?", UUID.class, quizId, student);
	}

	// --- banks -------------------------------------------------------------------------------------------------------------

	protected String banks(G g) {
		return g.base() + "/question-banks";
	}

	protected UUID bank(G g, Persona by, String visibility, UUID subject) throws Exception {
		Map<String, Object> body = map("name", "Bank " + visibility, "visibility", visibility);
		if (subject != null) {
			body.put("subjectId", subject);
		}
		return id(call(HttpMethod.POST, banks(g), by, body, 201));
	}

	protected static Map<String, Object> trueFalse(String prompt, boolean right) {
		return map("type", "TRUE_FALSE", "prompt", prompt, "points", 1, "key", map("value", right), "explanation", "CANARY-EXPLAIN-SINGLE", "difficulty", 2);
	}

	protected UUID question(G g, Persona by, UUID bankId, Map<String, Object> body) throws Exception {
		return id(call(HttpMethod.POST, banks(g) + "/" + bankId + "/questions", by, body, 201));
	}

	protected void approve(G g, Persona by, UUID bankId, UUID questionId, int version, int status) throws Exception {
		call(HttpMethod.POST, banks(g) + "/" + bankId + "/questions/approve", by, map("questions", List.of(map("questionId", questionId, "expectedVersion", version))),
				status);
	}

	/** An approved true/false question of the bank. */
	protected UUID approved(G g, Persona by, UUID bankId, String prompt) throws Exception {
		UUID q = question(g, by, bankId, trueFalse(prompt, true));
		approve(g, by, bankId, q, 1, 200);
		return q;
	}

	protected String compose(G g, UUID quizId) {
		return quizzes(g, g.class1A()) + "/" + quizId + "/questions/from-bank";
	}

}
