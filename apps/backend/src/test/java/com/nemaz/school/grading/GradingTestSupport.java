package com.nemaz.school.grading;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * A school with grading switched on (SCHOOL_BASIC plus the flag), two academic periods, two classes (1A, 1B) with three subjects,
 * every kind of teacher of 1A (lead, co-teacher, subject teachers of Maths and English, an assistant), students and every kind of
 * guardian link. The school's country is the fixture default (the templates of the seed apply).
 */
abstract class GradingTestSupport extends AuthTestSupport {

	@Autowired
	protected PlatformConfigurationService configuration;

	@Autowired
	protected SettingsService settings;

	protected record G(UUID schoolId, Persona admin, UUID year, UUID period1, UUID period2, UUID class1A, UUID class1B, UUID maths,
			UUID english, UUID science, UUID leadId, Persona lead, UUID coId, Persona co, UUID mathsTeacherId, Persona mathsTeacher,
			UUID englishTeacherId, Persona englishTeacher, UUID assistantId, Persona assistant, UUID teacherBId, Persona teacherB, UUID a1,
			Persona studentA1, UUID a2, Persona studentA2, UUID b1, Persona studentB1, Persona gA1, Persona gA1Second, Persona gRestricted,
			Persona gNoAcademics, Persona gRevoked, Persona gPending, Persona gA2, Persona outsider, Persona otherAdmin, UUID otherSchool) {

		String base() {
			return "/api/v1/schools/" + this.schoolId;
		}

		String grading() {
			return base() + "/grading";
		}

		String cls(UUID classId) {
			return base() + "/classes/" + classId;
		}

		String assessments() {
			return cls(this.class1A) + "/assessments";
		}

	}

	protected G g(String label) throws Exception {
		UUID school = this.personas.newSchool(label);
		subscribe(school);
		this.configuration.setFeatureOverride("grading", SettingScope.school(school), true, null, this.personas.platformAdmin().userId());
		UUID year = this.personas.currentYear(school);
		UUID period1 = period(school, year, "Term 1", 1, "2025-09-01", "2026-01-31");
		UUID period2 = period(school, year, "Term 2", 2, "2026-02-01", "2026-07-31");
		Persona admin = this.personas.schoolAdmin(school, label + "-admin");
		UUID class1A = this.personas.newClass(school, "1A");
		UUID class1B = this.personas.newClass(school, "1B");
		UUID maths = subject(school, "Maths", "M");
		UUID english = subject(school, "English", "E");
		UUID science = subject(school, "Science", "S");
		for (UUID c : List.of(class1A, class1B)) {
			for (UUID s : List.of(maths, english, science)) {
				this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", c, s, school);
			}
		}
		UUID lead = this.personas.newTeacher(school, label + "-lead");
		UUID co = this.personas.newTeacher(school, label + "-co");
		UUID mathsT = this.personas.newTeacher(school, label + "-maths");
		UUID englishT = this.personas.newTeacher(school, label + "-english");
		UUID assistant = this.personas.newTeacher(school, label + "-assistant");
		UUID teacherB = this.personas.newTeacher(school, label + "-teacherB");
		this.personas.addTeacherToClass(school, class1A, lead, "LEAD", null);
		this.personas.addTeacherToClass(school, class1A, co, "CO_TEACHER", null);
		this.personas.addTeacherToClass(school, class1A, mathsT, "SUBJECT_TEACHER", maths);
		this.personas.addTeacherToClass(school, class1A, englishT, "SUBJECT_TEACHER", english);
		this.personas.addTeacherToClass(school, class1A, assistant, "ASSISTANT", null);
		this.personas.addTeacherToClass(school, class1B, teacherB, "LEAD", null);
		UUID a1 = this.personas.newStudent(school, "Abel");
		UUID a2 = this.personas.newStudent(school, "Bethlehem");
		UUID b1 = this.personas.newStudent(school, "Dawit");
		this.personas.addStudentToClass(school, class1A, a1);
		this.personas.addStudentToClass(school, class1A, a2);
		this.personas.addStudentToClass(school, class1B, b1);
		Persona gA1 = guardian(label + "-gA1", a1, "ACTIVE", false);
		Persona gA1Second = guardian(label + "-gA1b", a1, "ACTIVE", false);
		Persona gRestricted = guardian(label + "-gRestricted", a1, "ACTIVE", true);
		Persona gNoAcademics = guardian(label + "-gNoAcademics", a1, "ACTIVE", false);
		this.jdbc.update("update student_guardians set can_view_academics = false where guardian_id = ?", gNoAcademics.userId());
		Persona gRevoked = guardian(label + "-gRevoked", a1, "REVOKED", false);
		Persona gPending = guardian(label + "-gPending", a1, "PENDING", false);
		Persona gA2 = guardian(label + "-gA2", a2, "ACTIVE", false);
		UUID otherSchool = this.personas.newSchool(label + "-other");
		Persona otherAdmin = this.personas.schoolAdmin(otherSchool, label + "-other-admin");
		return new G(school, admin, year, period1, period2, class1A, class1B, maths, english, science, lead, this.personas.personaFor(label + "-lead", lead),
				co, this.personas.personaFor(label + "-co", co), mathsT, this.personas.personaFor(label + "-maths", mathsT), englishT,
				this.personas.personaFor(label + "-english", englishT), assistant, this.personas.personaFor(label + "-assistant", assistant), teacherB,
				this.personas.personaFor(label + "-teacherB", teacherB), a1, this.personas.personaFor(label + "-abel", a1), a2,
				this.personas.personaFor(label + "-beth", a2), b1, this.personas.personaFor(label + "-dawit", b1), gA1, gA1Second, gRestricted,
				gNoAcademics, gRevoked, gPending, gA2, this.personas.newUser(label + "-outsider"), otherAdmin, otherSchool);
	}

	protected void subscribe(UUID school) {
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", school);
	}

	private UUID period(UUID school, UUID year, String name, int sequence, String from, String to) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into academic_periods (id, academic_year_id, school_id, name, period_type, sequence, starts_on, ends_on)
				values (?, ?, ?, ?, 'TERM', ?, cast(? as date), cast(? as date))""", id, year, school, name, sequence, from, to);
		return id;
	}

	private UUID subject(UUID school, String name, String code) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, ?, ?)", id, school, name, code);
		return id;
	}

	private Persona guardian(String label, UUID student, String status, boolean restricted) {
		Persona persona = this.personas.newUser(label);
		this.personas.linkGuardian(student, persona.userId(), status, restricted);
		return persona;
	}

	protected void setting(UUID schoolId, String key, Object value) {
		this.settings.set(key, SettingScope.school(schoolId), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	// --- building --------------------------------------------------------------------------------------

	protected static Map<String, Object> map(Object... keyValues) {
		Map<String, Object> out = new LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			out.put((String) keyValues[i], keyValues[i + 1]);
		}
		return out;
	}

	/** An EXAM of the class for a subject and period, created by {@code by}; returns its id. */
	protected UUID assessment(G g, UUID classId, UUID subjectId, UUID periodId, String title, int max, Double weight, Persona by) throws Exception {
		Map<String, Object> body = map("assessmentType", "EXAM", "title", title, "maxScore", max);
		if (subjectId != null) {
			body.put("subjectId", subjectId);
		}
		if (periodId != null) {
			body.put("academicPeriodId", periodId);
		}
		if (weight != null) {
			body.put("weight", weight);
		}
		return id(call(HttpMethod.POST, g.cls(classId) + "/assessments", by, body, 201));
	}

	protected static Map<String, Object> mark(UUID student, Object score) {
		return map("studentId", student, "score", score);
	}

	protected static Map<String, Object> markAt(UUID student, Object score, Integer expectedVersion) {
		Map<String, Object> m = map("studentId", student, "score", score);
		if (expectedVersion != null) {
			m.put("expectedVersion", expectedVersion);
		}
		return m;
	}

	@SafeVarargs
	protected final JsonNode enter(G g, UUID classId, UUID assessmentId, Persona by, Map<String, Object>... entries) throws Exception {
		return call(HttpMethod.PUT, g.cls(classId) + "/assessments/" + assessmentId + "/results", by, map("entries", List.of(entries)), 200);
	}

	protected JsonNode publishAssessment(G g, UUID classId, UUID assessmentId, Persona by) throws Exception {
		return call(HttpMethod.POST, g.cls(classId) + "/assessments/" + assessmentId + "/publish", by, null, 200);
	}

	protected static UUID id(JsonNode node) {
		return UUID.fromString(node.get("id").asString());
	}

	/** The stored result of one student (as the grader reads it), or null. */
	protected JsonNode resultOf(G g, UUID classId, UUID assessmentId, UUID student, Persona by) throws Exception {
		JsonNode all = get(g.cls(classId) + "/assessments/" + assessmentId + "/results", by);
		for (JsonNode r : all.get("results")) {
			if (student.toString().equals(r.get("studentId").asString())) {
				return r;
			}
		}
		return null;
	}

	/** The {@code code} of every outcome, in order ("" for none). */
	protected static List<String> codes(JsonNode outcomes) {
		List<String> out = new ArrayList<>();
		for (JsonNode o : outcomes) {
			out.add((o.get("code") == null || o.get("code").isNull()) ? "" : o.get("code").asString());
		}
		return out;
	}

	/** True when the JSON has no such field or it is null (null fields are left out of the answers). */
	protected static boolean nothing(JsonNode node, String field) {
		return node.get(field) == null || node.get(field).isNull();
	}

	protected static BigDecimal dec(JsonNode node) {
		return (node == null || node.isNull()) ? null : new BigDecimal(node.asString());
	}

	// --- calls ------------------------------------------------------------------------------------------

	protected ResultActions perform(HttpMethod method, String url, Persona as, Object body) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url);
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		if (as != null) {
			builder = builder.with(as.bearer());
		}
		return this.mvc.perform(builder);
	}

	protected JsonNode call(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isEqualTo(status);
		String content = response.getContentAsString();
		return content.isBlank() ? null : this.json.readTree(content);
	}

	protected JsonNode get(String url, Persona as) throws Exception {
		return call(HttpMethod.GET, url, as, null, 200);
	}

	protected int statusOf(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

	/** The error code of a failing call. */
	protected String failure(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		return call(method, url, as, body, status).get("code").asString();
	}

	// --- notifications -------------------------------------------------------------------------------------

	protected List<JsonNode> inbox(UUID userId) {
		List<JsonNode> out = new ArrayList<>();
		for (Map<String, Object> row : this.jdbc.queryForList(
				"select title, body, data::text as data from notifications where user_id = ? and type_code = 'RESULTS_PUBLISHED' order by created_at", userId)) {
			out.add(this.json.valueToTree(row));
		}
		return out;
	}

	protected void awaitInbox(UUID userId, int count) {
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(inbox(userId)).hasSize(count));
	}

	/** Waits until the publication listeners of this school have completed, so that "nobody else was told" can be asserted. */
	protected void settle(UUID schoolId) {
		await("grading events").atMost(java.time.Duration.ofSeconds(30))
			.pollInterval(java.time.Duration.ofMillis(50))
			.until(() -> this.jdbc.queryForObject("""
					select count(*) from event_publication where completion_date is null and event_type like '%.grading.%'
					  and position(?::text in serialized_event::text) > 0""", Integer.class, schoolId.toString()) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, schoolId, "RESULTS_PUBLISHED");
	}

}
