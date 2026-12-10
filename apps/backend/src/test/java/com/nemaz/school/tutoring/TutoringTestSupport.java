package com.nemaz.school.tutoring;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * The tutoring (learners) tests, M44: the marketplace switched on for the platform and off again afterwards (the shipped default),
 * adults made verified through a date of birth, children linked through the guardian fixtures, and the calls as real users.
 */
abstract class TutoringTestSupport extends AuthTestSupport {

	static final String LEARNERS = "/api/v1/tutoring/learners";

	@Autowired
	protected SettingsService settings;

	@BeforeEach
	void marketplaceOn() {
		set("tutoring.enabled", true);
	}

	@AfterEach
	void marketplaceOff() {
		try {
			this.settings.clear("tutoring.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			// nothing to clear
		}
	}

	protected void set(String key, Object value) {
		this.settings.set(key, SettingScope.platform(), this.json.valueToTree(value), this.personas.platformAdmin().userId());
	}

	/** A verified adult: a verified phone and a date of birth showing 40. */
	protected Persona adult(String label) {
		Persona p = this.personas.newUser(label);
		this.personas.setDateOfBirth(p.userId(), LocalDate.now(ZoneOffset.UTC).minusYears(40));
		return p;
	}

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

	protected static Map<String, Object> map(Object... keysAndValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keysAndValues.length; i += 2) {
			map.put((String) keysAndValues[i], keysAndValues[i + 1]);
		}
		return map;
	}

	protected static String code(JsonNode problem) {
		return problem.path("code").asString();
	}

	/** The API leaves out what is null. */
	protected static boolean absent(JsonNode node, String field) {
		return node.path(field).isMissingNode() || node.path(field).isNull();
	}

	protected static UUID id(JsonNode node) {
		return UUID.fromString(node.get("id").asString());
	}

	protected JsonNode own(Persona who, String firstName, int year, int month) throws Exception {
		return call(HttpMethod.POST, LEARNERS, who, map("kind", "OWN", "firstName", firstName, "birthYear", year, "birthMonth", month), 201);
	}

	/** A child of a school (managed student account) the adult is linked to through an ACTIVE guardian link; answers the child's id. */
	protected UUID linkedChild(Persona adult, String givenName) {
		UUID school = this.personas.newSchool("tutoring-school-" + UUID.randomUUID().toString().substring(0, 8));
		UUID child = this.personas.newStudent(school, givenName);
		this.personas.setDateOfBirth(child, LocalDate.now(ZoneOffset.UTC).minusYears(10).minusMonths(3));
		this.personas.linkGuardian(child, adult.userId(), "ACTIVE", false);
		// the school that verified the link is the school whose grade is read
		this.jdbc.update("update student_guardians set verified_by_school_id = ? where student_id = ? and guardian_id = ?", school, child, adult.userId());
		return child;
	}

	/**
	 * Adds a linked child as a learner and answers the full view read with GET: the create answer itself carries ids only (it is kept by the
	 * idempotency store), which is checked here every time.
	 */
	protected JsonNode linkedLearner(Persona guardian, UUID child) throws Exception {
		JsonNode created = call(HttpMethod.POST, LEARNERS, guardian, map("kind", "LINKED", "studentId", child), 201);
		assertThat(created.propertyNames()).doesNotContain("firstName", "gradeLabel", "ageYears", "birthYear", "birthMonth", "grade");
		assertThat(created.get("studentId").asString()).isEqualTo(child.toString());
		return call(HttpMethod.GET, LEARNERS + "/" + id(created), guardian, null, 200);
	}

	/** Puts the child into a class of the school whose grade level is named {@code grade}. */
	protected void inGrade(UUID child, String grade, int sequence) {
		UUID school = this.jdbc.queryForObject("select school_id from school_students where student_id = ?", UUID.class, child);
		UUID level = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, ?, ?)", level, school, grade, sequence);
		UUID klass = this.personas.newClass(school, "Class of " + grade);
		this.jdbc.update("update classes set grade_level_id = ? where id = ?", level, klass);
		this.personas.addStudentToClass(school, klass, child);
	}

	/** An ACTIVE curriculum level offered in the country of the tests (and the rows to remove afterwards). */
	protected UUID offeredLevel(String tag) {
		UUID system = Ids.newId();
		UUID version = Ids.newId();
		UUID level = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, 'ET', ?, 'System')", system, "SYS_" + tag.toUpperCase());
		this.jdbc.update("insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, status) values (?, ?, 'V', ?, '2020-01-01', 'ACTIVE')",
				version, system, tag);
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, ?, '{\"en\": \"Grade 5\"}'::jsonb, 5)", level, version,
				"L5-" + tag);
		return level;
	}

	/** Removes the learners that point at test levels, then the levels, versions and systems made by {@link #offeredLevel}. */
	protected void dropLevels() {
		String systems = "select id from education_systems where code ~ '^SYS_Q[0-9A-F]{8}$'";
		String versions = "select id from curriculum_versions where education_system_id in (" + systems + ")";
		this.jdbc.update("delete from tutoring_learners where grade_level_id in (select id from academic_levels where curriculum_version_id in (" + versions + "))");
		this.jdbc.update("delete from academic_levels where curriculum_version_id in (" + versions + ")");
		this.jdbc.update("delete from curriculum_versions where id in (" + versions + ")");
		this.jdbc.update("delete from education_systems where id in (" + systems + ")");
	}

	protected static List<String> names(JsonNode list) {
		return list.get("items").valueStream().map((l) -> l.get("firstName").asString()).toList();
	}

}
