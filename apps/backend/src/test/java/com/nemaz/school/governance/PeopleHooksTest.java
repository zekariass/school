package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21b hooks of the people, academic and imports modules: the export holds only the person's own rows (never a classmate's, a
 * group's name, a login code or another person's contact), the erasure strips and ends what it must, keeps an administrator's
 * membership while a role is active, leaves a held school alone and is idempotent.
 */
@IntegrationTest
class PeopleHooksTest extends HookTestSupport {

	private record World(UUID school, UUID classId, UUID teacher, UUID abel, UUID bethlehem, UUID group) {
	}

	private World world(String label) {
		UUID school = this.personas.newSchool(label);
		UUID classId = this.personas.newClass(school, "1A");
		UUID teacher = this.personas.newTeacher(school, label + "-teacher");
		this.personas.addTeacherToClass(school, classId, teacher, "LEAD", null);
		UUID abel = this.personas.newStudent(school, "Abel");
		UUID bethlehem = this.personas.newStudent(school, "Bethlehem");
		this.personas.addStudentToClass(school, classId, abel);
		this.personas.addStudentToClass(school, classId, bethlehem);
		UUID group = Ids.newId();
		this.jdbc.update("insert into student_groups (id, class_id, school_id, name, created_by) values (?, ?, ?, 'Reading circle', ?)", group,
				classId, school, teacher);
		this.jdbc.update("insert into student_group_members (group_id, student_id) values (?, ?)", group, abel);
		this.jdbc.update("insert into student_group_members (group_id, student_id) values (?, ?)", group, bethlehem);
		return new World(school, classId, teacher, abel, bethlehem, group);
	}

	// --- academic ---------------------------------------------------------------------------------

	@Test
	void academicExportsOnlyTheOwnRosterRowsAndErasureEndsThemWithoutTouchingClassmates() {
		World w = world("m21b-academic");
		String student = exportJson("academic", w.abel());
		assertThat(student).contains("1A", w.group().toString()).doesNotContain("Reading circle", w.bethlehem().toString(), w.teacher().toString());
		String teacher = exportJson("academic", w.teacher());
		assertThat(teacher).contains("LEAD", "Reading circle", "1A").doesNotContain(w.abel().toString(), w.bethlehem().toString());
		assertThat(export("academic", UUID.randomUUID()).isEmpty()).isTrue();

		ErasureResult first = erase("academic", w.abel());
		assertThat(first.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from student_group_members where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from student_group_members where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(this.jdbc.queryForMap("select status, left_reason from class_students where student_id = ?", w.abel()))
			.containsEntry("status", "FORMER")
			.containsEntry("left_reason", "LEFT_SCHOOL");
		assertThat(this.jdbc.queryForObject("select status from class_students where student_id = ?", String.class, w.bethlehem()))
			.isEqualTo("ACTIVE");
		assertThat(erase("academic", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);

		// the teacher's open assignment ends; the group they made stays (a school record without personal values)
		assertThat(erase("academic", w.teacher()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select status from class_teachers where teacher_id = ?", String.class, w.teacher()))
			.isEqualTo("FORMER");
		assertThat(count("select count(*) from student_groups where id = ?", w.group())).isEqualTo(1);
	}

	@Test
	void aHeldSchoolKeepsItsRosterRows() {
		World w = world("m21b-academic-hold");
		ErasureResult result = erase("academic", w.abel(), Set.of(w.school()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from student_group_members where student_id = ?", w.abel())).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select status from class_students where student_id = ?", String.class, w.abel()))
			.isEqualTo("ACTIVE");
	}

	// --- people -----------------------------------------------------------------------------------

	@Test
	void peopleExportsTheSchoolRecordAndErasureStripsItAndEndsTheMembership() {
		World w = world("m21b-people");
		this.jdbc.update("update school_students set student_number = 'S-2026-001', external_ref = 'SIS-77', left_reason = 'moved' where student_id = ?",
				w.abel());
		this.jdbc.update("update school_students set student_number = 'S-2026-002' where student_id = ?", w.bethlehem());
		this.jdbc.update("update student_profiles set avatar_config = '{\"hat\":\"red\"}'::jsonb where user_id = ?", w.abel());
		String codeHash = "hash-" + Ids.newId();
		this.jdbc.update("""
				insert into student_login_codes (id, student_id, school_id, class_id, code_type, code_hash, issued_by)
				values (?, ?, ?, ?, 'TEXT', ?, ?)""", Ids.newId(), w.abel(), w.school(), w.classId(), codeHash, w.teacher());
		this.jdbc.update("update school_staff set job_title = 'Head of maths', employee_number = 'E-9' where user_id = ?", w.teacher());
		this.jdbc.update("update teacher_profiles set bio = 'Teaches since 2001', years_experience = 25 where user_id = ?", w.teacher());

		String student = exportJson("people", w.abel());
		assertThat(student).contains("S-2026-001", "TEXT", "red").doesNotContain(codeHash, "S-2026-002", "E-9", w.bethlehem().toString());
		String staff = exportJson("people", w.teacher());
		assertThat(staff).contains("Head of maths", "E-9", "Teaches since 2001").doesNotContain("S-2026", codeHash);

		assertThat(erase("people", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForMap("select student_number, external_ref, left_reason, status, left_on from school_students where student_id = ?",
				w.abel()))
			.containsEntry("student_number", null)
			.containsEntry("external_ref", null)
			.containsEntry("left_reason", null)
			.containsEntry("status", "WITHDRAWN")
			.doesNotContainEntry("left_on", null);
		assertThat(this.jdbc.queryForObject("select avatar_config from student_profiles where user_id = ?", String.class, w.abel())).isNull();
		assertThat(count("select count(*) from student_login_codes where student_id = ?", w.abel())).isZero();
		// a classmate is untouched
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, w.bethlehem()))
			.isEqualTo("S-2026-002");
		assertThat(erase("people", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);

		assertThat(erase("people", w.teacher()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForMap("select job_title, employee_number, status from school_staff where user_id = ?", w.teacher()))
			.containsEntry("job_title", null)
			.containsEntry("employee_number", null)
			.containsEntry("status", "FORMER");
		assertThat(this.jdbc.queryForMap("select bio, years_experience from teacher_profiles where user_id = ?", w.teacher()))
			.containsEntry("bio", null)
			.containsEntry("years_experience", null);
	}

	@Test
	void anActiveAdministrativeRoleKeepsTheStaffMembershipAndAHeldSchoolKeepsTheStudentRecord() {
		World w = world("m21b-people-role");
		UUID admin = this.personas.newTeacher(w.school(), "m21b-role-admin");
		this.personas.grant(admin, RoleCodes.SCHOOL_ADMIN, AccessScope.school(w.school()));
		this.jdbc.update("update school_staff set job_title = 'Principal' where user_id = ?", admin);
		ErasureResult result = erase("people", admin);
		assertThat(result.retained()).containsExactly(RetainedReason.ACTIVE_ROLE);
		assertThat(this.jdbc.queryForObject("select job_title from school_staff where user_id = ?", String.class, admin)).isEqualTo("Principal");

		this.jdbc.update("update school_students set student_number = 'H-1' where student_id = ?", w.abel());
		ErasureResult held = erase("people", w.abel(), Set.of(w.school()));
		assertThat(held.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(this.jdbc.queryForObject("select student_number from school_students where student_id = ?", String.class, w.abel()))
			.isEqualTo("H-1");
	}

	// --- imports ----------------------------------------------------------------------------------

	@Test
	void importsExportsOnlyTheOwnStagedDataAndErasureEmptiesIt() {
		World w = world("m21b-imports");
		UUID system = Ids.newId();
		this.jdbc.update("insert into external_systems (id, school_id, system_type, name) values (?, ?, 'CSV', 'CSV import')", system, w.school());
		this.jdbc.update("""
				insert into external_entity_mappings (id, school_id, external_system_id, entity_type, external_id, internal_id)
				values (?, ?, ?, 'STUDENT', 'SIS-ABEL', ?), (?, ?, ?, 'STUDENT', 'SIS-BETH', ?)""", Ids.newId(), w.school(), system, w.abel(),
				Ids.newId(), w.school(), system, w.bethlehem());
		UUID media = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, mime_type, media_kind, status)
				values (?, ?, ?, 'IMPORT_FILE', 'SCHOOL', ?, 'b', ?, 'text/csv', 'DOCUMENT', 'DELETED')""", media, w.teacher(), w.school(),
				w.school(), "k-" + Ids.newId());
		UUID job = Ids.newId();
		this.jdbc.update("""
				insert into import_jobs (id, school_id, import_type, source_media_id, source_filename, content_fingerprint, initiated_by)
				values (?, ?, 'STUDENTS', ?, 'roster.csv', ?, ?)""", job, w.school(), media, "a".repeat(64), w.teacher());
		this.jdbc.update("""
				insert into import_job_rows (id, import_job_id, school_id, row_number, raw_data, normalized_data, status, entity_type, entity_id)
				values (?, ?, ?, 2, '["Abel","Girma"]'::jsonb, '{"givenName":"Abel"}'::jsonb, 'VALID', 'STUDENT', ?),
				       (?, ?, ?, 3, '["Bethlehem","Tadesse"]'::jsonb, '{"givenName":"Bethlehem"}'::jsonb, 'VALID', 'STUDENT', ?)""",
				Ids.newId(), job, w.school(), w.abel(), Ids.newId(), job, w.school(), w.bethlehem());
		this.jdbc.update("insert into guardian_contact_candidates (id, school_id, student_id, relationship_type, name, phone_e164, status) values (?, ?, ?, 'MOTHER', 'Almaz Girma', '+251911000001', 'PENDING')",
				Ids.newId(), w.school(), w.abel());
		this.jdbc.update("insert into guardian_contact_candidates (id, school_id, student_id, relationship_type, name, phone_e164, status) values (?, ?, ?, 'FATHER', 'Tadesse B', '+251911000002', 'PENDING')",
				Ids.newId(), w.school(), w.bethlehem());

		String child = exportJson("imports", w.abel());
		assertThat(child).contains("SIS-ABEL", "Abel", "MOTHER").doesNotContain("Bethlehem", "SIS-BETH", "+2519110000", "Almaz Girma", "FATHER");

		assertThat(erase("imports", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForMap("select raw_data, normalized_data from import_job_rows where entity_id = ?", w.abel()))
			.containsEntry("raw_data", null)
			.containsEntry("normalized_data", null);
		assertThat(count("select count(*) from import_job_rows where entity_id = ? and normalized_data is not null", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from external_entity_mappings where internal_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from external_entity_mappings where internal_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(count("select count(*) from guardian_contact_candidates where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from guardian_contact_candidates where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(erase("imports", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);

		ErasureResult held = erase("imports", w.bethlehem(), Set.of(w.school()));
		assertThat(held.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from import_job_rows where entity_id = ? and normalized_data is not null", w.bethlehem())).isEqualTo(1);
	}

}
