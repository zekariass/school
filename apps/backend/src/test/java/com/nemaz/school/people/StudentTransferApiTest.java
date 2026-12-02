package com.nemaz.school.people;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.attendance.QrTestSupport;
import com.nemaz.school.support.IdCardsSwitch;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The transferred status (M35, D39): a status and nothing more. One transaction ends the memberships, the login codes, the
 * attendance credential and the ID cards; the guardian links and the child's identity stay; guardians are told with the school's
 * name only; an administrator undoes it; and only the school's managers may do either.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class StudentTransferApiTest extends QrTestSupport {

	@Autowired
	PlatformConfigurationService configuration;

	private Setup school(String label) {
		Setup s = setup(label);
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, s.schoolId());
		methods(s, ALL_METHODS.toArray(String[]::new));
		// the fixtures admit "today" by the database's clock; the tests set the application clock back to a Friday in November
		this.jdbc.update("update school_students set admission_on = date '2025-01-01' where school_id = ?", s.schoolId());
		atNoon();
		return s;
	}

	private String transfer(Setup s, UUID student) {
		return s.api() + "/students/" + student + "/mark-transferred";
	}

	private String reinstate(Setup s, UUID student) {
		return s.api() + "/students/" + student + "/reinstate";
	}

	/** A TEXT login code for the student, issued by the class's lead (shown once). */
	private String loginCode(Setup s, UUID student) throws Exception {
		JsonNode issued = call(HttpMethod.POST, s.api() + "/classes/" + s.classId() + "/login-codes", s.lead(),
				Map.of("type", "TEXT", "studentIds", List.of(student)), 200);
		return issued.get(0).get("textCode").asString();
	}

	private int signIn(String code) throws Exception {
		return postJson("/api/v1/auth/login-code", Map.of("code", code)).andReturn().getResponse().getStatus();
	}

	private int liveCodes(UUID student) {
		return count("select count(*) from student_login_codes where student_id = ? and revoked_at is null", student);
	}

	@Test
	void markingAStudentTransferredEndsEverythingInOneTransactionAndLeavesTheGuardianLinksAlone() throws Exception {
		Setup s = school("Transfer school");
		call(HttpMethod.POST, s.api() + "/id-card-templates", s.admin(), Map.of("name", "Pupil card"), 201);
		String card = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 201).get("qrPayload").asString();
		String code = loginCode(s, s.s1());
		assertThat(signIn(code)).isEqualTo(200);
		assertThat(scan(s, s.lead(), card, 200).get("result").asString()).isEqualTo("ACCEPTED");
		int links = count("select count(*) from student_guardians where student_id = ?", s.s1());
		assertThat(links).isEqualTo(2);

		JsonNode view = call(HttpMethod.POST, transfer(s, s.s1()), s.admin(), Map.of("leftOn", "2026-11-20"), 200);
		assertThat(view.get("status").asString()).isEqualTo("TRANSFERRED");
		assertThat(view.get("leftOn").asString()).isEqualTo("2026-11-20");
		assertThat(view.get("classes")).isEmpty();
		assertThat(this.jdbc.queryForMap("select status, left_on, left_reason from school_students where student_id = ?", s.s1()))
			.containsEntry("status", "TRANSFERRED")
			.containsEntry("left_reason", "TRANSFERRED_SCHOOL")
			.satisfies((row) -> assertThat(row.get("left_on").toString()).isEqualTo("2026-11-20"));
		// memberships, login codes, the attendance credential and the card are gone together
		assertThat(this.jdbc.queryForMap("select status, left_reason from class_students where student_id = ?", s.s1()))
			.containsEntry("status", "FORMER")
			.containsEntry("left_reason", "LEFT_SCHOOL");
		assertThat(liveCodes(s.s1())).isZero();
		assertThat(this.jdbc.queryForMap("select revoked_reason from attendance_credentials where student_id = ?", s.s1())).containsEntry("revoked_reason", "LEFT_SCHOOL");
		assertThat(this.jdbc.queryForMap("select status, revoked_reason from id_cards where student_id = ?", s.s1()))
			.containsEntry("status", "REVOKED")
			.containsEntry("revoked_reason", "TRANSFERRED");
		assertThat(count("select count(*) from attendance_credentials where student_id = ? and revoked_at is null", s.s1())).isZero();
		// a transferred student cannot sign in with an old code, and the kept card is refused at the scanner (and logged)
		assertThat(signIn(code)).isEqualTo(400);
		assertThat(scan(s, s.lead(), card, 409).get("result").asString()).isEqualTo("REJECTED_REVOKED");
		// the global identity and the guardian links are untouched
		assertThat(count("select count(*) from student_guardians where student_id = ? and status = 'ACTIVE'", s.s1())).isEqualTo(links);
		assertThat(count("select count(*) from student_profiles where user_id = ?", s.s1())).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from users where id = ?", String.class, s.s1())).isEqualTo("ACTIVE");
		// the audit row says who, when and how many: ids, the date and counts
		String audit = this.jdbc.queryForObject("select cast(metadata as text) from audit_logs where action = 'student.transfer' and school_id = ?", String.class,
				s.schoolId());
		assertThat(audit).contains("2026-11-20").contains("classMembershipsEnded").doesNotContain("Abel");
		assertThat(this.jdbc.queryForObject("select actor_user_id from audit_logs where action = 'student.transfer' and school_id = ?", UUID.class, s.schoolId()))
			.isEqualTo(s.admin().userId());
		// a student marked transferred is not offered for anything that needs a live enrolment
		assertThat(get(s.api() + "/students", s.admin()).get("items").toString()).doesNotContain(s.s1().toString());
		assertThat(get(s.api() + "/students?status=TRANSFERRED", s.admin()).get("items")).hasSize(1);
		assertThat(errorCode(call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 409))).contains("idcard.person_not_active");
		// a second mark, an unknown student and a bad date
		assertThat(errorCode(call(HttpMethod.POST, transfer(s, s.s1()), s.admin(), Map.of(), 409))).contains("student.not_enrolled");
		assertThat(errorCode(call(HttpMethod.POST, transfer(s, UUID.randomUUID()), s.admin(), Map.of(), 404))).contains("student.not_found");
		assertThat(errorCode(call(HttpMethod.POST, transfer(s, s.s2()), s.admin(), Map.of("leftOn", "2999-01-01"), 400))).contains("student.invalid_left_date");
		assertThat(errorCode(call(HttpMethod.POST, transfer(s, s.s2()), s.admin(), Map.of("leftOn", "2001-01-01"), 400))).contains("student.invalid_left_date");
		assertThat(this.jdbc.queryForObject("select status from school_students where student_id = ?", String.class, s.s2())).isEqualTo("ACTIVE");
		// the date defaults to today in the school's zone
		JsonNode today = call(HttpMethod.POST, transfer(s, s.s2()), s.admin(), null, 200);
		assertThat(today.get("leftOn").asString()).isEqualTo(today().toString());
	}

	@Test
	void guardiansSeeTransferredOnTheChildAndAreToldWithTheSchoolsNameOnly() throws Exception {
		Setup s = school("Transfer notice school");
		Persona restricted = this.personas.newUser("transfer-restricted");
		this.personas.linkGuardian(s.s1(), restricted.userId(), "ACTIVE", true);
		JsonNode before = get("/api/v1/me/children", s.guardian1());
		assertThat(before.get("children").get(0).get("schools").get(0).get("status").asString()).isEqualTo("ACTIVE");
		assertThat(before.get("children").get(0).get("schools").get(0).get("classes")).hasSize(1);

		call(HttpMethod.POST, transfer(s, s.s1()), s.admin(), Map.of("leftOn", "2026-11-25"), 200);
		JsonNode children = get("/api/v1/me/children", s.guardian1());
		assertThat(children.get("children")).hasSize(1);
		JsonNode schoolOfChild = children.get("children").get(0).get("schools").get(0);
		assertThat(schoolOfChild.get("status").asString()).isEqualTo("TRANSFERRED");
		assertThat(schoolOfChild.get("leftOn").asString()).isEqualTo("2026-11-25");
		assertThat(schoolOfChild.get("classes")).isEmpty();
		// both ordinary guardians are told once, the restricted one never; the text is the school's name and nothing else
		String schoolName = this.jdbc.queryForObject("select name from schools where id = ?", String.class, s.schoolId());
		for (Persona guardian : List.of(s.guardian1(), s.guardian2())) {
			List<Map<String, Object>> notes = this.jdbc.queryForList("select title, body, cast(data as text) as data from notifications where user_id = ? and type_code = 'STUDENT_ENROLMENT_CHANGED'",
					guardian.userId());
			assertThat(notes).hasSize(1);
			String text = notes.get(0).get("title") + " " + notes.get(0).get("body") + " " + notes.get(0).get("data");
			assertThat(text).contains(schoolName).doesNotContain("Abel").doesNotContain("2026-11-25").doesNotContain("TRANSFER").doesNotContain(s.s1().toString());
		}
		assertThat(count("select count(*) from notifications where user_id = ? and type_code = 'STUDENT_ENROLMENT_CHANGED'", restricted.userId())).isZero();
		assertThat(count("select count(*) from notifications where user_id = ? and type_code = 'STUDENT_ENROLMENT_CHANGED'", s.guardianOfS2().userId())).isZero();
		// the guardian of another child sees nothing change
		assertThat(get("/api/v1/me/children", s.guardianOfS2()).get("children").get(0).get("schools").get(0).get("status").asString()).isEqualTo("ACTIVE");
	}

	@Test
	void anAdministratorCanReinstateAndThenCardsCodesAndClassesAreAddedAgainByHand() throws Exception {
		Setup s = school("Reinstate school");
		call(HttpMethod.POST, s.api() + "/id-card-templates", s.admin(), Map.of("name", "Pupil card"), 201);
		String oldCard = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 201).get("qrPayload").asString();
		String oldCode = loginCode(s, s.s1());
		call(HttpMethod.POST, transfer(s, s.s1()), s.admin(), Map.of(), 200);
		// a student who is not transferred cannot be reinstated
		assertThat(errorCode(call(HttpMethod.POST, reinstate(s, s.s2()), s.admin(), null, 409))).contains("student.not_transferred");
		assertThat(errorCode(call(HttpMethod.POST, reinstate(s, UUID.randomUUID()), s.admin(), null, 404))).contains("student.not_found");

		JsonNode back = call(HttpMethod.POST, reinstate(s, s.s1()), s.admin(), null, 200);
		assertThat(back.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(back.has("leftOn") && !back.get("leftOn").isNull()).isFalse();
		assertThat(this.jdbc.queryForMap("select status, left_reason from school_students where student_id = ?", s.s1())).containsEntry("status", "ACTIVE").containsEntry("left_reason", null);
		// nothing that ended comes back by itself: the class, the code and the card are added again by hand
		assertThat(count("select count(*) from class_students where student_id = ? and status = 'ACTIVE'", s.s1())).isZero();
		assertThat(signIn(oldCode)).isEqualTo(400);
		assertThat(scan(s, s.lead(), oldCard, 409).get("result").asString()).isEqualTo("REJECTED_REVOKED");
		call(HttpMethod.POST, s.api() + "/classes/" + s.classId() + "/students", s.admin(), Map.of("studentIds", List.of(s.s1())), 200);
		String code = loginCode(s, s.s1());
		assertThat(signIn(code)).isEqualTo(200);
		JsonNode card = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 201);
		assertThat(scan(s, s.lead(), card.get("qrPayload").asString(), 200).get("result").asString()).isEqualTo("ACCEPTED");
		// the guardian is told again (a new change), and the audit has both rows
		assertThat(count("select count(*) from notifications where user_id = ? and type_code = 'STUDENT_ENROLMENT_CHANGED'", s.guardian1().userId())).isEqualTo(2);
		assertThat(this.jdbc.queryForList("select action from audit_logs where school_id = ? and action in ('student.transfer', 'student.reinstate') order by occurred_at, id",
				String.class, s.schoolId())).containsExactly("student.transfer", "student.reinstate");
		// once more, and a student who already has another live enrolment in the school cannot come back twice
		call(HttpMethod.POST, transfer(s, s.s1()), s.admin(), Map.of(), 200);
		this.jdbc.update("insert into school_students (id, school_id, student_id, status, admission_on) values (?, ?, ?, 'ACTIVE', current_date)", UUID.randomUUID(), s.schoolId(),
				s.s1());
		assertThat(errorCode(call(HttpMethod.POST, reinstate(s, s.s1()), s.admin(), null, 409))).contains("student.already_enrolled");
	}

	@Test
	void onlyTheSchoolsManagersMayMarkAStudentTransferredOrReinstateOne() throws Exception {
		Setup s = school("Transfer access school");
		UUID otherSchool = this.personas.newSchool("Transfer access other school");
		Persona otherAdmin = this.personas.schoolAdmin(otherSchool, "transfer-other-admin");
		Persona campusAdmin = this.personas.withRole("transfer-campus-admin", "CAMPUS_ADMIN",
				com.nemaz.school.common.security.AccessScope.campus(s.schoolId(), campus(s.schoolId())));
		// teachers (the lead too), assistants and students cannot; a teacher cannot mark a student of their own class
		for (Persona denied : List.of(s.lead(), s.subject(), s.assistant(), s.student1(), campusAdmin)) {
			assertThat(call(HttpMethod.POST, transfer(s, s.s2()), denied, Map.of(), 403)).as(denied.name()).isNotNull();
			assertThat(call(HttpMethod.POST, reinstate(s, s.s2()), denied, null, 403)).as(denied.name()).isNotNull();
		}
		// guardians, strangers and another school's administrator are told the school does not exist for them
		for (Persona hidden : List.of(s.guardian1(), s.guardianOfS2(), otherAdmin, this.personas.newUser("transfer-stranger"))) {
			assertThat(call(HttpMethod.POST, transfer(s, s.s2()), hidden, Map.of(), 404)).as(hidden.name()).isNotNull();
			assertThat(call(HttpMethod.POST, reinstate(s, s.s2()), hidden, null, 404)).as(hidden.name()).isNotNull();
		}
		assertThat(perform(HttpMethod.POST, transfer(s, s.s2()), null, Map.of()).andReturn().getResponse().getStatus()).isEqualTo(401);
		// another school's administrator cannot reach this student through their own school either
		assertThat(errorCode(call(HttpMethod.POST, "/api/v1/schools/" + otherSchool + "/students/" + s.s2() + "/mark-transferred", otherAdmin, Map.of(), 404)))
			.contains("student.not_found");
		assertThat(this.jdbc.queryForObject("select status from school_students where student_id = ?", String.class, s.s2())).isEqualTo("ACTIVE");
		assertThat(count("select count(*) from audit_logs where school_id = ? and action = 'student.transfer'", s.schoolId())).isZero();
		// the administrator can, and it needs no switch: the status is available to every school
		IdCardsSwitch.off(this.configuration, this.personas, s.schoolId());
		call(HttpMethod.POST, transfer(s, s.s2()), s.admin(), Map.of(), 200);
	}

	private UUID campus(UUID schoolId) {
		UUID campus = UUID.randomUUID();
		this.jdbc.update("insert into campuses (id, school_id, name, code) values (?, ?, 'Campus', 'C')", campus, schoolId);
		return campus;
	}

	@Test
	void anotherSchoolCanAddTheSameChildWithoutADuplicateProfileAndTheGuardianSeesBothSchools() throws Exception {
		Setup s = school("Transfer from school");
		call(HttpMethod.POST, transfer(s, s.s1()), s.admin(), Map.of(), 200);
		UUID receiving = this.personas.newSchool("Transfer to school");
		// the receiving school enrols the same child (the data model: one global identity, one enrolment per school)
		this.jdbc.update("insert into school_students (id, school_id, student_id, status, admission_on) values (?, ?, ?, 'ACTIVE', current_date)", UUID.randomUUID(),
				receiving, s.s1());
		assertThat(count("select count(*) from student_profiles where user_id = ?", s.s1())).isEqualTo(1);
		assertThat(count("select count(*) from school_students where student_id = ?", s.s1())).isEqualTo(2);
		List<JsonNode> schools = new java.util.ArrayList<>();
		get("/api/v1/me/children", s.guardian1()).get("children").get(0).get("schools").forEach(schools::add);
		assertThat(schools).extracting((n) -> n.get("status").asString()).containsExactlyInAnyOrder("TRANSFERRED", "ACTIVE");
		// the student's own sign-in is not blocked by the old school: the new enrolment is live
		assertThat(count("select count(*) from school_students where student_id = ? and status = 'ACTIVE'", s.s1())).isEqualTo(1);
		// bulk numbering never numbers a transferred student
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, s.schoolId());
		call(HttpMethod.POST, s.api() + "/student-number-formats", s.admin(), Map.of("prefix", "T"), 201);
		JsonNode dry = call(HttpMethod.POST, s.api() + "/student-numbers/generation", s.admin(), Map.of("dryRun", true), 200);
		assertThat(dry.get("order").toString()).doesNotContain(s.s1().toString());
	}

	@Test
	void withdrawingAStudentAlsoEndsTheirCardInTheSameTransaction() throws Exception {
		Setup s = school("Withdraw card school");
		call(HttpMethod.POST, s.api() + "/id-card-templates", s.admin(), Map.of("name", "Pupil card"), 201);
		String card = call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/id-cards", s.admin(), null, 201).get("qrPayload").asString();
		call(HttpMethod.POST, s.api() + "/students/" + s.s1() + "/withdraw", s.admin(), null, 200);
		assertThat(this.jdbc.queryForMap("select status, revoked_reason from id_cards where student_id = ?", s.s1()))
			.containsEntry("status", "REVOKED")
			.containsEntry("revoked_reason", "LEFT_SCHOOL");
		assertThat(count("select count(*) from attendance_credentials where student_id = ? and revoked_at is null", s.s1())).isZero();
		assertThat(scan(s, s.lead(), card, 409).get("result").asString()).isEqualTo("REJECTED_REVOKED");
		// a withdrawal is not a transfer: nobody is told
		assertThat(count("select count(*) from notifications where type_code = 'STUDENT_ENROLMENT_CHANGED' and school_id = ?", s.schoolId())).isZero();
	}

	@Test
	void aStudentWithoutCardsCodesOrGuardiansCanBeTransferredToo(CapturedOutput output) throws Exception {
		Setup s = school("Transfer plain school");
		UUID plain = this.personas.newStudent(s.schoolId(), "Plain Pupil");
		this.jdbc.update("update school_students set admission_on = date '2025-01-01' where student_id = ?", plain);
		call(HttpMethod.POST, transfer(s, plain), s.admin(), Map.of(), 200);
		assertThat(this.jdbc.queryForObject("select status from school_students where student_id = ?", String.class, plain)).isEqualTo("TRANSFERRED");
		assertThat(output.getOut()).doesNotContain("Plain Pupil");
	}

}
