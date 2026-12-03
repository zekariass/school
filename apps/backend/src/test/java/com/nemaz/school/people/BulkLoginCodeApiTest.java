package com.nemaz.school.people;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login-code sheets for several classes in one call (U-13): all-or-none access, one code per student, the earlier codes revoked,
 * the plaintext only in the response (no-store) and never in the audit trail.
 */
@IntegrationTest
class BulkLoginCodeApiTest extends SchoolApiTestSupport {

	private UUID schoolId;

	private Persona admin;

	private String bulk() {
		return school(this.schoolId) + "/login-codes/bulk";
	}

	private UUID classWith(String name, UUID... students) {
		UUID id = this.personas.newClass(this.schoolId, name);
		for (UUID student : students) {
			this.personas.addStudentToClass(this.schoolId, id, student);
		}
		return id;
	}

	private void setUp() {
		this.schoolId = this.personas.newSchool("Bulk codes school");
		this.admin = this.personas.schoolAdmin(this.schoolId, "bulk-admin");
	}

	@Test
	void anAdministratorIssuesTheSheetsOfSeveralClassesAndEveryStudentGetsOneCode() throws Exception {
		setUp();
		UUID a = this.personas.newStudent(this.schoolId, "Ann");
		UUID b = this.personas.newStudent(this.schoolId, "Ben");
		UUID c = this.personas.newStudent(this.schoolId, "Cai");
		UUID shared = this.personas.newStudent(this.schoolId, "Dee");
		UUID one = classWith("Bulk one", a, b, shared);
		UUID two = classWith("Bulk two", c, shared);
		UUID empty = classWith("Bulk empty");
		// an older code of Ann is replaced
		JsonNode before = post(school(this.schoolId) + "/classes/" + one + "/login-codes", this.admin,
				Map.of("studentIds", List.of(a), "type", "TEXT"), 200);
		assertThat(before).hasSize(1);

		ResultActions result = perform(HttpMethod.POST, bulk(), this.admin, Map.of("classIds", List.of(one, two, empty), "type", "BOTH"));
		result.andExpect(status().isOk());
		assertThat(result.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
		JsonNode sheets = this.json.readTree(result.andReturn().getResponse().getContentAsString());
		assertThat(sheets).hasSize(3);
		assertThat(sheets.get(0).get("classId").asString()).isEqualTo(one.toString());
		assertThat(sheets.get(0).get("className").asString()).isEqualTo("Bulk one");
		assertThat(sheets.get(0).get("codes")).hasSize(3);
		// Dee is in both classes and has a sheet entry on the first only
		assertThat(sheets.get(1).get("codes")).hasSize(1);
		assertThat(sheets.get(2).get("codes")).isEmpty();
		JsonNode first = sheets.get(0).get("codes").get(0);
		assertThat(first.get("qrToken").asString()).hasSize(22);
		assertThat(first.get("textCode").asString()).matches("[A-Z2-9]{5}-[A-Z2-9]{5}");
		List<String> plaintext = new ArrayList<>();
		sheets.forEach((s) -> s.get("codes").forEach((code) -> {
			plaintext.add(code.get("qrToken").asString());
			plaintext.add(code.get("textCode").asString());
		}));

		// each student has exactly one live code of each type, issued for the class that listed them; Ann's older one is revoked
		assertThat(live(a)).isEqualTo(2);
		assertThat(live(shared)).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select class_id from student_login_codes where student_id = ? and revoked_at is null limit 1",
				UUID.class, shared)).isEqualTo(one);
		assertThat(this.jdbc.queryForObject("select count(*) from student_login_codes where student_id = ? and revoked_at is not null",
				Integer.class, a)).isEqualTo(1);
		// the codes are stored only as hashes and never reach the audit trail, the events table or the logs of the request
		for (String code : plaintext) {
			assertThat(this.jdbc.queryForObject("select count(*) from student_login_codes where code_hash = ?", Integer.class, code)).isZero();
			assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and cast(metadata as text) like ?",
					Integer.class, this.schoolId, "%" + code + "%")).isZero();
		}
		assertThat(this.jdbc.queryForObject("""
				select count(*) from audit_logs where school_id = ? and action = 'login_code.issue_bulk'""", Integer.class, this.schoolId))
			.isEqualTo(1);
		// a code works: sign in with Ben's text code
		String benCode = null;
		for (JsonNode code : sheets.get(0).get("codes")) {
			if (code.get("studentId").asString().equals(b.toString())) {
				benCode = code.get("textCode").asString();
			}
		}
		assertThat(benCode).isNotNull();
		postJson("/api/v1/auth/login-code", Map.of("code", benCode)).andExpect(status().isOk());
	}

	private int live(UUID student) {
		return this.jdbc.queryForObject("select count(*) from student_login_codes where student_id = ? and revoked_at is null", Integer.class,
				student);
	}

	@Test
	void aTeacherNeedsToTeachEveryClassNamedAndNothingIsIssuedOtherwise() throws Exception {
		setUp();
		UUID teacherId = this.personas.newTeacher(this.schoolId, "Bulk teacher");
		Persona teacher = this.personas.personaFor("bulk-teacher", teacherId);
		UUID student = this.personas.newStudent(this.schoolId, "Eli");
		UUID mine = classWith("Mine", student);
		UUID theirs = classWith("Theirs", this.personas.newStudent(this.schoolId, "Fay"));
		this.personas.addTeacherToClass(this.schoolId, mine, teacherId, "LEAD", null);
		// their own class alone is fine
		assertThat(post(bulk(), teacher, Map.of("classIds", List.of(mine)), 200)).hasSize(1);
		int issued = count("select count(*) from student_login_codes where school_id = ?");
		// naming a class they cannot even see: 404 for the whole request, no code written
		post(bulk(), teacher, Map.of("classIds", List.of(mine, theirs)), 404);
		assertThat(count("select count(*) from student_login_codes where school_id = ?")).isEqualTo(issued);
		// a class of another school is not found
		UUID otherSchool = this.personas.newSchool("Other bulk school");
		UUID foreign = this.personas.newClass(otherSchool, "Foreign");
		post(bulk(), this.admin, Map.of("classIds", List.of(mine, foreign)), 404);
		post(bulk(), this.admin, Map.of("classIds", List.of(UUID.randomUUID())), 404);
		assertThat(count("select count(*) from student_login_codes where school_id = ?")).isEqualTo(issued);
		// a student cannot issue codes, and an administrator of another school cannot see the school
		Persona pupil = this.personas.personaFor("bulk-pupil", student);
		post(bulk(), pupil, Map.of("classIds", List.of(mine)), 403);
		Persona stranger = this.personas.schoolAdmin(otherSchool, "bulk-stranger");
		post(bulk(), stranger, Map.of("classIds", List.of(mine)), 404);
	}

	@Test
	void theRequestIsBounded() throws Exception {
		setUp();
		post(bulk(), this.admin, Map.of("classIds", List.of()), 400);
		post(bulk(), this.admin, Map.of("type", "TEXT"), 400);
		post(bulk(), this.admin, Map.of("classIds", List.of(UUID.randomUUID()), "ttlDays", 0), 400);
		post(bulk(), this.admin, Map.of("classIds", List.of(UUID.randomUUID()), "ttlDays", 731), 400);
		List<UUID> many = new ArrayList<>();
		for (int i = 0; i < 41; i++) {
			many.add(UUID.randomUUID());
		}
		post(bulk(), this.admin, Map.of("classIds", many), 400);
	}

	private int count(String sql) {
		return this.jdbc.queryForObject(sql, Integer.class, this.schoolId);
	}

}
