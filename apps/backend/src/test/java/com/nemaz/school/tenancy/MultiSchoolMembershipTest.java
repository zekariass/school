package com.nemaz.school.tenancy;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * People who belong to SEVERAL schools with the same account: a teacher in both, a guardian with a child in each, a staff
 * member of one school who is only a parent in the other, and one administrator of both. Every school-scoped call must see only
 * the school of its path, rights must not follow the person across, and the same person's ids from one school must be refused
 * (404) under the other school's path. Written for docs/as-built/multi-school-verification.md.
 */
@IntegrationTest
class MultiSchoolMembershipTest extends SchoolApiTestSupport {

	private UUID schoolA;

	private UUID schoolB;

	private UUID classA;

	private UUID classB;

	private UUID studentA;

	private UUID studentB;

	private Persona adminA;

	private Persona adminB;

	/** A teacher of both schools: LEAD of a class in each. */
	private Persona teacher;

	/** A guardian of one child in each school. */
	private Persona guardian;

	/** Teaches at school A, and is only a parent at school B. */
	private Persona staffParent;

	/** The administrator of both schools. */
	private Persona adminBoth;

	@BeforeEach
	void twoSchools() {
		this.schoolA = this.personas.newSchool("Multi A");
		this.schoolB = this.personas.newSchool("Multi B");
		this.adminA = this.personas.schoolAdmin(this.schoolA, "multi-admin-a");
		this.adminB = this.personas.schoolAdmin(this.schoolB, "multi-admin-b");
		this.classA = this.personas.newClass(this.schoolA, "5A");
		this.classB = this.personas.newClass(this.schoolB, "6B");
		this.studentA = this.personas.newStudent(this.schoolA, "Student of A");
		this.studentB = this.personas.newStudent(this.schoolB, "Student of B");
		this.personas.addStudentToClass(this.schoolA, this.classA, this.studentA);
		this.personas.addStudentToClass(this.schoolB, this.classB, this.studentB);

		UUID teacherId = this.personas.newTeacher(this.schoolA, "Teacher of both");
		addStaff(this.schoolB, teacherId, "TEACHER");
		this.personas.addTeacherToClass(this.schoolA, this.classA, teacherId, "LEAD", null);
		this.personas.addTeacherToClass(this.schoolB, this.classB, teacherId, "LEAD", null);
		this.teacher = this.personas.personaFor("teacher-both", teacherId);

		Persona parent = this.personas.newUser("guardian-both");
		this.personas.linkGuardian(this.studentA, parent.userId(), "ACTIVE", false);
		this.personas.linkGuardian(this.studentB, parent.userId(), "ACTIVE", false);
		this.guardian = parent;

		UUID staffParentId = this.personas.newTeacher(this.schoolA, "Teacher at A, parent at B");
		this.personas.addTeacherToClass(this.schoolA, this.classA, staffParentId, "CO_TEACHER", null);
		this.personas.linkGuardian(this.studentB, staffParentId, "ACTIVE", false);
		this.staffParent = this.personas.personaFor("staff-parent", staffParentId);

		Persona both = this.personas.schoolAdmin(this.schoolA, "multi-admin-both");
		this.personas.grant(both.userId(), "SCHOOL_ADMIN", AccessScope.school(this.schoolB));
		this.adminBoth = both;
	}

	private void addStaff(UUID schoolId, UUID userId, String staffType) {
		this.jdbc.update("""
				insert into school_staff (id, school_id, user_id, staff_type, status, started_on)
				values (?, ?, ?, ?, 'ACTIVE', current_date)""", Ids.newId(), schoolId, userId, staffType);
	}

	private int status(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

	private static List<String> ids(JsonNode page) {
		JsonNode items = page.has("items") ? page.get("items") : page;
		return items.valueStream().map((n) -> n.get("id").asString()).toList();
	}

	@Test
	void aTeacherOfTwoSchoolsSeesEachSchoolsClassesOnlyUnderItsOwnPath() throws Exception {
		assertThat(ids(get(school(this.schoolA) + "/classes?mine=true", this.teacher))).containsExactly(this.classA.toString());
		assertThat(ids(get(school(this.schoolB) + "/classes?mine=true", this.teacher))).containsExactly(this.classB.toString());
		// the other school's class under this school's path is nothing
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/classes/" + this.classB, this.teacher, null)).isEqualTo(404);
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/classes/" + this.classA, this.teacher, null)).isEqualTo(404);
		String today = LocalDate.now().toString();
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/classes/" + this.classB + "/attendance?date=" + today, this.teacher, null))
			.isEqualTo(404);
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/classes/" + this.classB + "/attendance?date=" + today, this.teacher, null))
			.isEqualTo(200);
		// the student lists of the two schools never mix
		assertThat(ids(get(school(this.schoolA) + "/students?limit=100", this.teacher))).doesNotContain(this.studentB.toString());
		assertThat(ids(get(school(this.schoolB) + "/students?limit=100", this.teacher))).doesNotContain(this.studentA.toString());
	}

	@Test
	void aTeacherOfTwoSchoolsCannotUseOneSchoolsStudentInTheOthersRoll() throws Exception {
		String today = LocalDate.now().toString();
		Map<String, Object> mark = Map.of("date", today, "slot", "DAY",
				"records", List.of(Map.of("studentId", this.studentB.toString(), "status", "ABSENT")));
		int refused = status(HttpMethod.PUT, school(this.schoolA) + "/classes/" + this.classA + "/attendance", this.teacher, mark);
		assertThat(refused).isBetween(400, 499);
		assertThat(this.jdbc.queryForObject("select count(*) from attendance_records where student_id = ?", Integer.class, this.studentB))
			.isZero();
		// and the roll of the other school's class under this school's path is not there
		assertThat(status(HttpMethod.PUT, school(this.schoolA) + "/classes/" + this.classB + "/attendance", this.teacher, mark)).isEqualTo(404);
	}

	@Test
	void aGuardianOfChildrenInTwoSchoolsSeesEachChildUnderItsOwnSchool() throws Exception {
		JsonNode me = get("/api/v1/me/children", this.guardian);
		assertThat(me.get("children")).hasSize(2);
		for (JsonNode child : me.get("children")) {
			assertThat(child.get("schools")).as("one school per child").hasSize(1);
		}
		// each child under the other school's path is refused (a guardian's rights do not follow the account across)
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/students/" + this.studentB, this.guardian, null)).isEqualTo(404);
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/students/" + this.studentA, this.guardian, null)).isEqualTo(404);
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/students/" + this.studentA, this.guardian, null)).isEqualTo(200);
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/students/" + this.studentB, this.guardian, null)).isEqualTo(200);
		// a guardian never reads a roster, in either school
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/classes/" + this.classA + "/students", this.guardian, null)).isBetween(403, 404);
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/classes/" + this.classB + "/students", this.guardian, null)).isBetween(403, 404);
	}

	@Test
	void aStaffMemberOfOneSchoolWhoIsOnlyAParentInTheOtherHasNoStaffRightsThere() throws Exception {
		// the same answers again and again, so that a per-person cache could not carry the staff rights across
		for (int i = 0; i < 5; i++) {
			assertThat(status(HttpMethod.GET, school(this.schoolA) + "/classes/" + this.classA + "/students", this.staffParent, null)).isEqualTo(200);
			assertThat(status(HttpMethod.GET, school(this.schoolB) + "/classes/" + this.classB + "/students", this.staffParent, null)).isBetween(403, 404);
			assertThat(status(HttpMethod.GET, school(this.schoolB) + "/students?limit=5", this.staffParent, null)).isBetween(403, 404);
			assertThat(status(HttpMethod.GET, school(this.schoolA) + "/students?limit=5", this.staffParent, null)).isEqualTo(200);
		}
		// at B he is the parent of one child
		JsonNode me = get("/api/v1/me/children", this.staffParent);
		assertThat(me.get("children")).hasSize(1);
		assertThat(me.get("children").get(0).get("schools").get(0).get("schoolId").asString()).isEqualTo(this.schoolB.toString());
	}

	@Test
	void anAdministratorOfBothSchoolsSeesEachListOnlyUnderItsOwnPath() throws Exception {
		assertThat(ids(get(school(this.schoolA) + "/students?limit=100", this.adminBoth))).contains(this.studentA.toString())
			.doesNotContain(this.studentB.toString());
		assertThat(ids(get(school(this.schoolB) + "/students?limit=100", this.adminBoth))).contains(this.studentB.toString())
			.doesNotContain(this.studentA.toString());
		assertThat(ids(get(school(this.schoolA) + "/classes", this.adminBoth))).containsExactly(this.classA.toString());
		assertThat(ids(get(school(this.schoolB) + "/classes", this.adminBoth))).containsExactly(this.classB.toString());
		// a class of the other school is 404 even for a person who administers both
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/classes/" + this.classB, this.adminBoth, null)).isEqualTo(404);
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/classes/" + this.classA, this.adminBoth, null)).isEqualTo(404);
		// the single-school administrators stay in their school
		assertThat(status(HttpMethod.GET, school(this.schoolB) + "/students?limit=5", this.adminA, null)).isEqualTo(404);
		assertThat(status(HttpMethod.GET, school(this.schoolA) + "/students?limit=5", this.adminB, null)).isEqualTo(404);
	}

	@Test
	void anObjectOfOneSchoolCannotBeNamedInABodyOfTheOther() throws Exception {
		// the administrator of both schools writes in school A and names the class of school B: nothing is created
		Map<String, Object> announcement = Map.of("title", "Wrong school", "body", "x", "type", "NORMAL", "mode", "DRAFT", "audiences",
				List.of(Map.of("type", "CLASS", "classId", this.classB.toString(), "roles", List.of("GUARDIAN"))));
		assertThat(status(HttpMethod.POST, school(this.schoolA) + "/announcements", this.adminBoth, announcement)).isEqualTo(404);
		assertThat(this.jdbc.queryForObject("select count(*) from announcements where title = 'Wrong school'", Integer.class)).isZero();
		// a class with a student of the other school
		Map<String, Object> newClass = Map.of("name", "Mixed", "studentIds", List.of(this.studentB.toString()));
		assertThat(status(HttpMethod.POST, school(this.schoolA) + "/classes", this.adminBoth, newClass)).isBetween(400, 409);
		assertThat(this.jdbc.queryForObject("select count(*) from classes where name = 'Mixed'", Integer.class)).isZero();
	}

	@Test
	void theSameIdempotencyKeyOnTheOtherSchoolsPathIsNotAReplay() throws Exception {
		String key = UUID.randomUUID().toString();
		Map<String, Object> body = Map.of("title", "Key probe", "body", "x", "type", "NORMAL", "mode", "DRAFT", "audiences",
				List.of(Map.of("type", "SCHOOL", "roles", List.of("GUARDIAN"))));
		var first = perform(HttpMethod.POST, school(this.schoolA) + "/announcements", this.adminBoth, body, key).andReturn().getResponse();
		var other = perform(HttpMethod.POST, school(this.schoolB) + "/announcements", this.adminBoth, body, key).andReturn().getResponse();
		var again = perform(HttpMethod.POST, school(this.schoolA) + "/announcements", this.adminBoth, body, key).andReturn().getResponse();
		assertThat(first.getStatus()).isEqualTo(201);
		// the key belongs to one request (method, path, query, body): another school's path is refused, never answered with A's object
		assertThat(other.getStatus()).isEqualTo(422);
		assertThat(other.getHeader("Idempotent-Replayed")).isNull();
		assertThat(errorCode(this.json.readTree(other.getContentAsString()))).contains("idempotency.key_reused");
		// the same request in the same school is the replay
		assertThat(again.getStatus()).isEqualTo(201);
		assertThat(again.getHeader("Idempotent-Replayed")).isEqualTo("true");
		assertThat(this.json.readTree(again.getContentAsString()).get("id")).isEqualTo(this.json.readTree(first.getContentAsString()).get("id"));
	}

	private org.springframework.test.web.servlet.ResultActions perform(HttpMethod method, String url, Persona as, Object body, String idempotencyKey)
			throws Exception {
		var builder = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(method, url)
			.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body))
			.header("Idempotency-Key", idempotencyKey)
			.with(as.bearer());
		return this.mvc.perform(builder);
	}

}
