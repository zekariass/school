package com.nemaz.school.academic;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.people.StudentGraduated;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The year-end rollover (U-13): the preview is what the commit does, a re-run duplicates nothing, held-back, graduating,
 * transferred and ambiguous students are handled as the plan says, an interrupted commit resumes, and the old year's history
 * (memberships, rolls, points) is kept. Authorization and year rules are checked at the end.
 */
@IntegrationTest
@RecordApplicationEvents
class RolloverApiTest extends SchoolApiTestSupport {

	@Autowired
	ApplicationEvents events;

	/** A school with grades 7, 8 and 9 (9 is the final one), an old and a new year and classes with students. */
	private final class Scenario {

		final UUID schoolId = RolloverApiTest.this.personas.newSchool("Rollover school");

		final Persona admin = RolloverApiTest.this.personas.schoolAdmin(this.schoolId, "rollover-admin");

		final UUID oldYear = RolloverApiTest.this.personas.currentYear(this.schoolId);

		UUID newYear;

		UUID g7;

		UUID g8;

		UUID g9;

		UUID c7a;

		UUID c8a;

		UUID c9a;

		UUID misc;

		UUID chess;

		UUID s71;

		UUID s72;

		UUID s81;

		UUID s82;

		UUID s83;

		UUID s91;

		UUID s92;

		UUID s93;

		String base() {
			return school(this.schoolId);
		}

	}

	private Scenario scenario() throws Exception {
		Scenario s = new Scenario();
		LocalDate start = this.jdbc.queryForObject("select starts_on from academic_years where id = ?", LocalDate.class, s.oldYear);
		s.newYear = uuid(post(s.base() + "/academic-years", s.admin,
				Map.of("name", "Next year", "startsOn", start.plusYears(1).toString(), "endsOn", start.plusYears(2).minusDays(1).toString()),
				201), "id");
		s.g7 = grade(s, "Grade 7", "7", 1);
		s.g8 = grade(s, "Grade 8", "8", 2);
		s.g9 = grade(s, "Grade 9", "9", 3);
		s.c7a = homeroom(s, "7A", s.g7);
		s.c8a = homeroom(s, "8A", s.g8);
		s.c9a = homeroom(s, "9A", s.g9);
		s.misc = homeroom(s, "Misc", null);
		s.chess = uuid(post(s.base() + "/classes", s.admin, Map.of("name", "Chess", "classType", "CLUB"), 201), "id");
		s.s71 = student(s, s.c7a, "Seven One");
		s.s72 = student(s, s.c7a, "Seven Two");
		s.s81 = student(s, s.c8a, "Eight One");
		s.s82 = student(s, s.c8a, "Eight Two");
		s.s83 = student(s, s.c8a, "Eight Three");
		s.s91 = student(s, s.c9a, "Nine One");
		s.s92 = student(s, s.c9a, "Nine Two");
		s.s93 = student(s, s.c9a, "Nine Three");
		this.personas.addStudentToClass(s.schoolId, s.chess, s.s81);
		// the third nine moved to another school: still on the old roll, no longer enrolled here
		this.jdbc.update("update school_students set status = 'TRANSFERRED', left_on = current_date where student_id = ? and school_id = ?",
				s.s93, s.schoolId);
		return s;
	}

	private UUID grade(Scenario s, String name, String code, int sequence) throws Exception {
		return uuid(post(s.base() + "/grade-levels", s.admin, Map.of("name", name, "code", code, "sequence", sequence), 201), "id");
	}

	private UUID homeroom(Scenario s, String name, UUID gradeLevelId) throws Exception {
		Map<String, Object> body = new java.util.HashMap<>(Map.of("name", name, "classType", "HOMEROOM"));
		if (gradeLevelId != null) {
			body.put("gradeLevelId", gradeLevelId);
		}
		return uuid(post(s.base() + "/classes", s.admin, body, 201), "id");
	}

	private UUID student(Scenario s, UUID classId, String name) {
		UUID id = this.personas.newStudent(s.schoolId, name);
		this.personas.addStudentToClass(s.schoolId, classId, id);
		return id;
	}

	private Map<String, Object> request(Scenario s, Object... extra) {
		Map<String, Object> body = new java.util.HashMap<>(Map.of("fromYearId", s.oldYear, "toYearId", s.newYear));
		for (int i = 0; i < extra.length; i += 2) {
			body.put((String) extra[i], extra[i + 1]);
		}
		return body;
	}

	private JsonNode preview(Scenario s, Object... extra) throws Exception {
		return post(s.base() + "/rollovers/preview", s.admin, request(s, extra), 201);
	}

	private JsonNode commit(Scenario s, UUID job, int status) throws Exception {
		return post(s.base() + "/rollovers/" + job + "/commit", s.admin, null, status);
	}

	private Set<UUID> liveMembers(UUID classId) {
		return new HashSet<>(this.jdbc.queryForList("select student_id from class_students where class_id = ? and status = 'ACTIVE'",
				UUID.class, classId));
	}

	private UUID newClass(Scenario s, String name) {
		return this.jdbc.queryForObject("select id from classes where school_id = ? and academic_year_id = ? and lower(name) = lower(?)",
				UUID.class, s.schoolId, s.newYear, name);
	}

	private Map<String, Object> membership(UUID classId, UUID studentId) {
		return this.jdbc.queryForMap("select status, left_reason from class_students where class_id = ? and student_id = ?", classId,
				studentId);
	}

	private JsonNode classPlan(JsonNode plan, UUID classId) {
		for (JsonNode c : plan.get("classes")) {
			if (c.get("sourceClassId").asString().equals(classId.toString())) {
				return c;
			}
		}
		throw new AssertionError("class not in plan: " + classId);
	}

	@Test
	void thePreviewShowsWhereEveryoneGoesAndChangesNothing() throws Exception {
		Scenario s = scenario();
		int classesBefore = count("select count(*) from classes where school_id = ?", s.schoolId);
		int membershipsBefore = count("select count(*) from class_students where school_id = ?", s.schoolId);
		JsonNode preview = preview(s, "heldBackStudentIds", List.of(s.s82, s.s92));
		JsonNode plan = preview.get("plan");
		JsonNode totals = plan.get("totals");
		assertThat(totals.get("sourceClasses").asInt()).isEqualTo(4);
		assertThat(totals.get("classesToCreate").asInt()).isEqualTo(2);
		assertThat(totals.get("classesToReuse").asInt()).isZero();
		assertThat(totals.get("promoted").asInt()).isEqualTo(4);
		assertThat(totals.get("heldBack").asInt()).isEqualTo(2);
		assertThat(totals.get("graduating").asInt()).isEqualTo(1);
		assertThat(totals.get("skippedStudents").asInt()).isEqualTo(1);
		assertThat(totals.get("conflicts").asInt()).isEqualTo(1);
		assertThat(plan.get("conflicts").get(0).get("code").asString()).isEqualTo("CLASS_NO_GRADE_LEVEL");
		assertThat(plan.get("fingerprint").asString()).hasSize(64);

		JsonNode seven = classPlan(plan, s.c7a);
		assertThat(seven.get("status").asString()).isEqualTo("PLANNED");
		assertThat(seven.get("moves")).hasSize(1);
		assertThat(seven.get("moves").get(0).get("kind").asString()).isEqualTo("PROMOTE");
		assertThat(seven.get("moves").get(0).get("targetClassName").asString()).isEqualTo("8A");
		assertThat(seven.get("moves").get(0).get("targetGradeLevelName").asString()).isEqualTo("Grade 8");
		assertThat(seven.get("moves").get(0).get("studentIds")).hasSize(2);
		JsonNode eight = classPlan(plan, s.c8a);
		assertThat(eight.get("moves").get(0).get("kind").asString()).isEqualTo("PROMOTE");
		assertThat(eight.get("moves").get(0).get("targetClassName").asString()).isEqualTo("9A");
		assertThat(eight.get("moves").get(1).get("kind").asString()).isEqualTo("REPEAT");
		assertThat(eight.get("moves").get(1).get("targetClassName").asString()).isEqualTo("8A");
		JsonNode nine = classPlan(plan, s.c9a);
		assertThat(nine.get("moves").get(0).get("kind").asString()).isEqualTo("REPEAT");
		assertThat(nine.get("moves").get(1).get("kind").asString()).isEqualTo("GRADUATE");
		assertThat(nine.get("skippedStudents")).hasSize(1);
		assertThat(nine.get("skippedStudents").get(0).get("reason").asString()).isEqualTo("NOT_ENROLLED");
		JsonNode misc = classPlan(plan, s.misc);
		assertThat(misc.get("status").asString()).isEqualTo("SKIPPED");
		assertThat(misc.get("skipReason").asString()).isEqualTo("NO_GRADE_LEVEL");

		// a dry run: no class, no membership and no enrollment changed (only the job row exists)
		assertThat(count("select count(*) from classes where school_id = ?", s.schoolId)).isEqualTo(classesBefore);
		assertThat(count("select count(*) from class_students where school_id = ?", s.schoolId)).isEqualTo(membershipsBefore);
		assertThat(count("select count(*) from school_students where school_id = ? and status = 'GRADUATED'", s.schoolId)).isZero();
		assertThat(get(s.base() + "/rollovers/" + uuid(preview, "jobId"), s.admin).get("status").asString()).isEqualTo("PREVIEWED");
	}

	@Test
	void theCommitDoesWhatThePreviewShowedAndKeepsTheHistory() throws Exception {
		Scenario s = scenario();
		// history of the old year that the rollover must leave alone: a roll, a point and a graduate's login code
		UUID roll = Ids.newId();
		this.jdbc.update("""
				insert into attendance_sessions (id, school_id, class_id, attendance_date, slot, taken_by, taken_at)
				values (?, ?, ?, current_date, 'DAY', ?, now())""", roll, s.schoolId, s.c8a, s.s81);
		UUID category = Ids.newId();
		this.jdbc.update("insert into point_categories (id, school_id, name_i18n) values (?, ?, '{\"en\": \"Rollover\"}')", category,
				s.schoolId);
		this.jdbc.update("""
				insert into point_transactions (id, school_id, student_id, context, academic_year_id, category_id, polarity, points, awarder_role)
				values (?, ?, ?, 'SCHOOL', ?, ?, 'POSITIVE', 3, 'SYSTEM')""", Ids.newId(), s.schoolId, s.s81, s.oldYear, category);
		JsonNode codes = post(s.base() + "/classes/" + s.c9a + "/login-codes", s.admin,
				Map.of("studentIds", List.of(s.s91), "type", "TEXT"), 200);
		String graduateCode = codes.get(0).get("textCode").asString();
		postJson("/api/v1/auth/login-code", Map.of("code", graduateCode)).andExpect(
				org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

		JsonNode preview = preview(s, "heldBackStudentIds", List.of(s.s82, s.s92));
		UUID job = uuid(preview, "jobId");
		JsonNode totals = preview.get("plan").get("totals");
		JsonNode done = commit(s, job, 200);

		assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
		JsonNode result = done.get("result");
		// preview equals commit
		assertThat(result.get("classesCreated").asInt()).isEqualTo(totals.get("classesToCreate").asInt());
		assertThat(result.get("classesReused").asInt()).isEqualTo(totals.get("classesToReuse").asInt());
		assertThat(result.get("promoted").asInt()).isEqualTo(totals.get("promoted").asInt());
		assertThat(result.get("heldBack").asInt()).isEqualTo(totals.get("heldBack").asInt());
		assertThat(result.get("graduated").asInt()).isEqualTo(totals.get("graduating").asInt());
		assertThat(result.get("sourceClassesDone").asInt()).isEqualTo(3);

		UUID eight = newClass(s, "8A");
		UUID nine = newClass(s, "9A");
		assertThat(this.jdbc.queryForObject("select grade_level_id from classes where id = ?", UUID.class, eight)).isEqualTo(s.g8);
		assertThat(this.jdbc.queryForObject("select grade_level_id from classes where id = ?", UUID.class, nine)).isEqualTo(s.g9);
		assertThat(this.jdbc.queryForObject("select class_type from classes where id = ?", String.class, nine)).isEqualTo("HOMEROOM");
		assertThat(liveMembers(eight)).containsExactlyInAnyOrder(s.s71, s.s72, s.s82);
		assertThat(liveMembers(nine)).containsExactlyInAnyOrder(s.s81, s.s83, s.s92);
		// no teacher was carried over
		assertThat(count("select count(*) from class_teachers where class_id in (?, ?)", eight, nine)).isZero();

		// the old memberships ended with their reason; nothing was deleted
		assertThat(membership(s.c7a, s.s71)).containsEntry("status", "FORMER").containsEntry("left_reason", "PROMOTED");
		assertThat(membership(s.c8a, s.s81)).containsEntry("left_reason", "PROMOTED");
		assertThat(membership(s.c8a, s.s82)).containsEntry("status", "FORMER").containsEntry("left_reason", "HELD_BACK");
		assertThat(membership(s.c9a, s.s92)).containsEntry("left_reason", "HELD_BACK");
		assertThat(membership(s.c9a, s.s91)).containsEntry("status", "FORMER").containsEntry("left_reason", "GRADUATED");
		assertThat(membership(s.chess, s.s81)).containsEntry("status", "FORMER").containsEntry("left_reason", "PROMOTED");
		// the transferred student and the class without a grade level were not touched
		assertThat(membership(s.c9a, s.s93)).containsEntry("status", "ACTIVE");
		assertThat(this.jdbc.queryForObject("select status from school_students where student_id = ?", String.class, s.s93))
			.isEqualTo("TRANSFERRED");

		// graduation ended the enrollment and the sign-in
		assertThat(this.jdbc.queryForMap("select status, left_reason from school_students where student_id = ?", s.s91))
			.containsEntry("status", "GRADUATED")
			.containsEntry("left_reason", "GRADUATED");
		assertThat(count("select count(*) from student_login_codes where student_id = ? and revoked_at is null", s.s91)).isZero();
		postJson("/api/v1/auth/login-code", Map.of("code", graduateCode)).andExpect(
				org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
		assertThat(this.events.stream(StudentGraduated.class).filter((e) -> e.studentId().equals(s.s91)).count()).isEqualTo(1);
		// the others still hold their enrollment
		assertThat(this.jdbc.queryForObject("select status from school_students where student_id = ?", String.class, s.s92))
			.isEqualTo("ACTIVE");

		// history untouched: the old classes, the roll and the point are where they were
		assertThat(this.jdbc.queryForObject("select academic_year_id from classes where id = ?", UUID.class, s.c8a)).isEqualTo(s.oldYear);
		assertThat(count("select count(*) from attendance_sessions where class_id = ?", s.c8a)).isEqualTo(1);
		assertThat(count("select count(*) from point_transactions where school_id = ? and academic_year_id = ?", s.schoolId, s.oldYear))
			.isEqualTo(1);
		assertThat(count("select count(*) from class_students where class_id = ?", s.c8a)).isEqualTo(3);

		// the same commit again changes and duplicates nothing and answers with the same result
		int classes = count("select count(*) from classes where school_id = ?", s.schoolId);
		int memberships = count("select count(*) from class_students where school_id = ?", s.schoolId);
		JsonNode again = commit(s, job, 200);
		assertThat(again.get("result")).isEqualTo(done.get("result"));
		assertThat(count("select count(*) from classes where school_id = ?", s.schoolId)).isEqualTo(classes);
		assertThat(count("select count(*) from class_students where school_id = ?", s.schoolId)).isEqualTo(memberships);
		// a fresh rollover of the same two years finds nothing left to move, creates nothing and leaves the result as it is
		JsonNode second = preview(s, "heldBackStudentIds", List.of(s.s82, s.s92));
		assertThat(second.get("plan").get("totals").get("promoted").asInt()).isZero();
		assertThat(second.get("plan").get("totals").get("graduating").asInt()).isZero();
		assertThat(second.get("plan").get("totals").get("classesToCreate").asInt()).isZero();
		JsonNode secondDone = commit(s, uuid(second, "jobId"), 200);
		assertThat(secondDone.get("status").asString()).isEqualTo("COMPLETED");
		assertThat(count("select count(*) from classes where school_id = ?", s.schoolId)).isEqualTo(classes);
		assertThat(count("select count(*) from class_students where school_id = ?", s.schoolId)).isEqualTo(memberships);
		// the held-back list is not kept once the job is done
		assertThat(this.jdbc.queryForObject("select options -> 'heldBackStudentIds' from rollover_jobs where id = ?", String.class, job))
			.isEqualTo("[]");
		assertThat(get(s.base() + "/rollovers", s.admin)).hasSize(2);
		// audit rows carry ids and counts, never names
		assertThat(count("select count(*) from audit_logs where school_id = ? and action in ('rollover.preview', 'rollover.commit', 'rollover.class', 'rollover.complete')",
				s.schoolId)).isGreaterThanOrEqualTo(6);
	}

	@Test
	void anInterruptedCommitResumesWithoutDuplicatingAnything() throws Exception {
		Scenario s = scenario();
		JsonNode preview = preview(s, "heldBackStudentIds", List.of(s.s82, s.s92));
		UUID job = uuid(preview, "jobId");
		JsonNode totals = preview.get("plan").get("totals");
		// the graduation of the nine (the last class to run) fails once: 7A and 8A are done, 9A is not
		this.databaseAdmin.jdbc().execute("create or replace function u13_boom() returns trigger as $$ begin raise exception 'u13 boom'; end $$ language plpgsql");
		this.databaseAdmin.jdbc().execute("create trigger u13_boom before update on school_students for each row when (new.student_id = '" + s.s91
				+ "' and new.status = 'GRADUATED') execute function u13_boom()");
		try {
			commit(s, job, 500);
		}
		finally {
			this.databaseAdmin.jdbc().execute("drop trigger u13_boom on school_students");
			this.databaseAdmin.jdbc().execute("drop function u13_boom()");
		}
		JsonNode partial = get(s.base() + "/rollovers/" + job, s.admin);
		assertThat(partial.get("status").asString()).isEqualTo("COMMITTING");
		assertThat(partial.get("lastErrorCode").asString()).isNotBlank();
		assertThat(partial.get("result").get("sourceClassesDone").asInt()).isEqualTo(2);
		assertThat(partial.get("result").get("graduated").asInt()).isZero();
		assertThat(membership(s.c9a, s.s91)).containsEntry("status", "ACTIVE");
		// while it is unfinished a new preview of the same years is refused: finish it first
		assertThat(errorCode(post(s.base() + "/rollovers/preview", s.admin, request(s), 409))).isEqualTo("rollover.in_progress");

		JsonNode done = commit(s, job, 200);
		assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
		assertThat(done.get("lastErrorCode")).isNull();
		JsonNode result = done.get("result");
		assertThat(result.get("classesCreated").asInt()).isEqualTo(totals.get("classesToCreate").asInt());
		assertThat(result.get("promoted").asInt()).isEqualTo(totals.get("promoted").asInt());
		assertThat(result.get("heldBack").asInt()).isEqualTo(totals.get("heldBack").asInt());
		assertThat(result.get("graduated").asInt()).isEqualTo(totals.get("graduating").asInt());
		assertThat(count("select count(*) from classes where school_id = ? and academic_year_id = ?", s.schoolId, s.newYear)).isEqualTo(2);
		assertThat(liveMembers(newClass(s, "8A"))).containsExactlyInAnyOrder(s.s71, s.s72, s.s82);
		assertThat(liveMembers(newClass(s, "9A"))).containsExactlyInAnyOrder(s.s81, s.s83, s.s92);
		assertThat(this.jdbc.queryForObject("select status from school_students where student_id = ?", String.class, s.s91))
			.isEqualTo("GRADUATED");
	}

	@Test
	void aChangedSchoolOrANewerPreviewStopsTheOldOne() throws Exception {
		Scenario s = scenario();
		UUID job = uuid(preview(s), "jobId");
		// a new pupil joins 7A after the preview: what was confirmed is no longer what would happen
		student(s, s.c7a, "Late Joiner");
		assertThat(errorCode(post(s.base() + "/rollovers/" + job + "/commit", s.admin, null, 409))).isEqualTo("rollover.plan_changed");
		assertThat(count("select count(*) from classes where school_id = ? and academic_year_id = ?", s.schoolId, s.newYear)).isZero();
		// the job is still previewed; a newer preview replaces it
		UUID newer = uuid(preview(s), "jobId");
		assertThat(newer).isNotEqualTo(job);
		assertThat(get(s.base() + "/rollovers/" + job, s.admin).get("status").asString()).isEqualTo("CANCELLED");
		assertThat(errorCode(post(s.base() + "/rollovers/" + job + "/commit", s.admin, null, 409))).isEqualTo("rollover.cancelled");
		assertThat(commit(s, newer, 200).get("result").get("promoted").asInt()).isEqualTo(6);
	}

	private record Teachers(UUID existing9, UUID lead, UUID kept) {
	}

	/** A lead and a co-teacher of 7A, a former lead of 8A, and a 9A of the new year that already has its own lead. */
	private Teachers teachers(Scenario s) throws Exception {
		UUID lead = this.personas.newTeacher(s.schoolId, "Lead Lena");
		UUID helper = this.personas.newTeacher(s.schoolId, "Helper Hana");
		this.personas.addTeacherToClass(s.schoolId, s.c7a, lead, "LEAD", null);
		this.personas.addTeacherToClass(s.schoolId, s.c7a, helper, "CO_TEACHER", null);
		UUID gone = this.personas.newTeacher(s.schoolId, "Gone Gina");
		this.personas.addTeacherToClass(s.schoolId, s.c8a, gone, "LEAD", null);
		this.jdbc.update("update school_staff set status = 'FORMER' where user_id = ?", gone);
		UUID kept = this.personas.newTeacher(s.schoolId, "Kept Kara");
		UUID existing9 = uuid(post(s.base() + "/classes", s.admin,
				Map.of("name", "9A", "gradeLevelId", s.g9, "classType", "HOMEROOM", "academicYearId", s.newYear), 201), "id");
		this.personas.addTeacherToClass(s.schoolId, existing9, kept, "LEAD", null);
		return new Teachers(existing9, lead, kept);
	}

	@Test
	void noTeacherIsCarriedOverUnlessTheRequestAsksForTheLead() throws Exception {
		Scenario s = scenario();
		Teachers t = teachers(s);
		commit(s, uuid(preview(s), "jobId"), 200);
		assertThat(count("select count(*) from class_teachers where class_id = ?", newClass(s, "8A"))).isZero();
		assertThat(count("select count(*) from class_teachers where class_id = ?", t.existing9())).isEqualTo(1);
	}

	@Test
	void theLeadTeacherIsCopiedOnlyToAClassWithoutOneAndOnlyWhileTheyStillTeach() throws Exception {
		Scenario s = scenario();
		Teachers t = teachers(s);
		JsonNode p = preview(s, "copyLeadTeacher", true);
		assertThat(get(s.base() + "/rollovers/" + uuid(p, "jobId"), s.admin).get("copyLeadTeacher").asBoolean()).isTrue();
		commit(s, uuid(p, "jobId"), 200);
		List<Map<String, Object>> teachers = this.jdbc.queryForList("select teacher_id, role, status from class_teachers where class_id = ?",
				newClass(s, "8A"));
		// only the ACTIVE lead of 7A: not the co-teacher
		assertThat(teachers).hasSize(1);
		assertThat(teachers.get(0)).containsEntry("teacher_id", t.lead()).containsEntry("role", "LEAD").containsEntry("status", "ACTIVE");
		// the former lead of 8A is not copied, and 9A keeps the lead it already had
		List<Map<String, Object>> nine = this.jdbc.queryForList("select teacher_id from class_teachers where class_id = ?", t.existing9());
		assertThat(nine).hasSize(1);
		assertThat(nine.get(0)).containsEntry("teacher_id", t.kept());
	}

	@Test
	void requestOverridesRenameSkipAndRedirectAndNothingIsDuplicatedWhenAClassAlreadyExists() throws Exception {
		Scenario s = scenario();
		// 9A of the new year already exists: it is reused, not duplicated
		UUID existing = uuid(post(s.base() + "/classes", s.admin,
				Map.of("name", "9a", "gradeLevelId", s.g9, "classType", "HOMEROOM", "academicYearId", s.newYear), 201), "id");
		JsonNode p = preview(s, "classOverrides", List.of(
				Map.of("sourceClassId", s.c7a, "name", "Eight Sunrise"),
				Map.of("sourceClassId", s.c9a, "skip", true),
				Map.of("sourceClassId", UUID.randomUUID(), "skip", true)),
				"heldBackStudentIds", List.of(s.s91, UUID.randomUUID()));
		JsonNode plan = p.get("plan");
		assertThat(classPlan(plan, s.c9a).get("status").asString()).isEqualTo("SKIPPED");
		assertThat(classPlan(plan, s.c9a).get("skipReason").asString()).isEqualTo("SKIPPED_BY_REQUEST");
		assertThat(classPlan(plan, s.c7a).get("moves").get(0).get("targetClassName").asString()).isEqualTo("Eight Sunrise");
		JsonNode eight = classPlan(plan, s.c8a);
		assertThat(eight.get("moves").get(0).get("existingClassId").asString()).isEqualTo(existing.toString());
		assertThat(plan.get("totals").get("classesToReuse").asInt()).isEqualTo(1);
		List<String> codes = new ArrayList<>();
		plan.get("conflicts").forEach((c) -> codes.add(c.get("code").asString()));
		assertThat(codes).contains("CLASS_NO_GRADE_LEVEL", "OVERRIDE_UNKNOWN_CLASS", "HELD_BACK_NOT_FOUND");
		JsonNode done = commit(s, uuid(p, "jobId"), 200);
		assertThat(done.get("result").get("classesCreated").asInt()).isEqualTo(1);
		assertThat(done.get("result").get("classesReused").asInt()).isEqualTo(1);
		assertThat(count("select count(*) from classes where school_id = ? and academic_year_id = ? and lower(name) = '9a'", s.schoolId,
				s.newYear)).isEqualTo(1);
		assertThat(liveMembers(existing)).containsExactlyInAnyOrder(s.s81, s.s82, s.s83);
		assertThat(liveMembers(newClass(s, "Eight Sunrise"))).containsExactlyInAnyOrder(s.s71, s.s72);
		// the skipped class kept its roll
		assertThat(liveMembers(s.c9a)).contains(s.s91, s.s92);
		// a grade level of another school is refused
		Scenario other = scenario();
		assertThat(errorCode(post(s.base() + "/rollovers/preview", s.admin,
				request(s, "classOverrides", List.of(Map.of("sourceClassId", s.c7a, "targetGradeLevelId", other.g9))), 404)))
			.isEqualTo("academic.grade_not_found");
		// promoting a class to another grade
		Scenario fresh = scenario();
		JsonNode redirected = preview(fresh, "classOverrides", List.of(Map.of("sourceClassId", fresh.c7a, "targetGradeLevelId", fresh.g9)));
		assertThat(classPlan(redirected.get("plan"), fresh.c7a).get("moves").get(0).get("targetGradeLevelName").asString())
			.isEqualTo("Grade 9");
	}

	@Test
	void onlyTheSchoolsAcademicAdministratorsMayRollOver() throws Exception {
		Scenario s = scenario();
		JsonNode p = preview(s);
		UUID job = uuid(p, "jobId");
		String rollovers = s.base() + "/rollovers";
		// an administrator of another school cannot even see this school
		Scenario other = scenario();
		for (HttpMethodCall c : List.of(new HttpMethodCall(HttpMethod.POST, rollovers + "/preview", request(s)),
				new HttpMethodCall(HttpMethod.POST, rollovers + "/" + job + "/commit", null),
				new HttpMethodCall(HttpMethod.GET, rollovers + "/" + job, null), new HttpMethodCall(HttpMethod.GET, rollovers, null))) {
			call(c.method(), c.url(), other.admin, c.body(), 404);
		}
		// a teacher and a student of the school are members without the permission
		UUID teacherId = this.personas.newTeacher(s.schoolId, "Roll Teacher");
		Persona teacher = this.personas.personaFor("roll-teacher", teacherId);
		Persona pupil = this.personas.personaFor("roll-pupil", s.s71);
		for (Persona who : List.of(teacher, pupil)) {
			for (HttpMethodCall c : List.of(new HttpMethodCall(HttpMethod.POST, rollovers + "/preview", request(s)),
					new HttpMethodCall(HttpMethod.POST, rollovers + "/" + job + "/commit", null),
					new HttpMethodCall(HttpMethod.GET, rollovers + "/" + job, null), new HttpMethodCall(HttpMethod.GET, rollovers, null))) {
				call(c.method(), c.url(), who, c.body(), 403);
			}
		}
		// a job of another school is not found through this school's path
		call(HttpMethod.GET, other.base() + "/rollovers/" + job, other.admin, null, 404);
		call(HttpMethod.POST, other.base() + "/rollovers/" + job + "/commit", other.admin, null, 404);
		// nothing was done by the refused calls
		assertThat(count("select count(*) from classes where school_id = ? and academic_year_id = ?", s.schoolId, s.newYear)).isZero();
	}

	private record HttpMethodCall(HttpMethod method, String url, Object body) {
	}

	@Test
	void theTwoYearsMustBelongToTheSchoolDifferAndBeInOrder() throws Exception {
		Scenario s = scenario();
		String url = s.base() + "/rollovers/preview";
		assertThat(errorCode(post(url, s.admin, Map.of("fromYearId", s.oldYear, "toYearId", s.oldYear), 400))).isEqualTo("rollover.same_year");
		assertThat(errorCode(post(url, s.admin, Map.of("fromYearId", s.newYear, "toYearId", s.oldYear), 409)))
			.isEqualTo("rollover.years_out_of_order");
		assertThat(errorCode(post(url, s.admin, Map.of("fromYearId", s.oldYear, "toYearId", UUID.randomUUID()), 404)))
			.isEqualTo("academic.year_not_found");
		assertThat(errorCode(post(url, s.admin, Map.of("fromYearId", s.oldYear, "toYearId", this.personas.fixture().yearA()), 404)))
			.isEqualTo("academic.year_not_found");
		this.jdbc.update("update academic_years set status = 'CLOSED' where id = ?", s.newYear);
		assertThat(errorCode(post(url, s.admin, Map.of("fromYearId", s.oldYear, "toYearId", s.newYear), 409))).isEqualTo("academic.year_closed");
		post(url, s.admin, Map.of("toYearId", s.newYear), 400);
		// the rollover leaves the school's current year to the administrator
		assertThat(this.jdbc.queryForObject("select is_current from academic_years where id = ?", Boolean.class, s.oldYear)).isTrue();
	}

	@Test
	void aStudentInTwoClassesOfTheYearIsLeftWhereTheyAreAndReported() throws Exception {
		Scenario s = scenario();
		this.personas.addStudentToClass(s.schoolId, s.c8a, s.s71);
		JsonNode p = preview(s);
		JsonNode plan = p.get("plan");
		List<String> codes = new ArrayList<>();
		plan.get("conflicts").forEach((c) -> codes.add(c.get("code").asString()));
		assertThat(codes).contains("MULTIPLE_CLASSES");
		commit(s, uuid(p, "jobId"), 200);
		assertThat(membership(s.c7a, s.s71)).containsEntry("status", "ACTIVE");
		assertThat(membership(s.c8a, s.s71)).containsEntry("status", "ACTIVE");
	}

	private int count(String sql, Object... args) {
		Integer n = this.jdbc.queryForObject(sql, Integer.class, args);
		return (n != null) ? n : 0;
	}

}
