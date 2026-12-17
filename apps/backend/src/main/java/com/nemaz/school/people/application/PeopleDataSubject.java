package com.nemaz.school.people.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.authorization.RoleAssignments;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The people module's data-subject hook (M21b): school profiles and memberships of students and staff, and the login-code rows of
 * students. The names, birth dates and contact details live in the account (the identity hook); this module holds what a school
 * recorded about the person.
 * <ul>
 * <li><b>Export</b>, the person's own rows: as a student, the school memberships (school, student number, status, admission and
 * leaving dates and reason), the profile (language, avatar settings) and the login codes issued to them (type, dates; never the
 * code or its hash); as staff, the memberships (school, type, job title, employee number, status, dates) and the teacher profile
 * (biography, years of experience).</li>
 * <li><b>Erasure:</b> the student's login codes are deleted; the school membership rows stay as the school's record that
 * somebody was enrolled, stripped of the student number, the SIS reference and the reason for leaving, and ended (WITHDRAWN) when
 * still open; the profile loses its avatar settings and language. A staff member's membership is stripped of job title, employee
 * number and SIS reference and ended (FORMER), the teacher profile loses biography and years of experience. <b>A person who holds
 * an ACTIVE administrative role keeps their staff membership untouched</b> (ACTIVE_ROLE, like the account: revoke the roles first).
 * Rows of a school under a legal hold are left alone ({@code LEGAL_HOLD}). Runs late ({@link #order()}): other hooks may still
 * need the memberships. Idempotent.</li>
 * </ul>
 */
@Component
class PeopleDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final RoleAssignments roles;

	private final Clock clock;

	PeopleDataSubject(JdbcClient jdbc, RoleAssignments roles, Clock clock) {
		this.jdbc = jdbc;
		this.roles = roles;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "people";
	}

	@Override
	public int order() {
		return 1000;
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "studentMemberships", ExportRows.list(this.jdbc, """
				select id, school_id, student_number, status, admission_on, left_on, left_reason, created_at
				from school_students where student_id = :u order by created_at, id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "studentProfile", ExportRows.list(this.jdbc, """
				select learning_language_code, avatar_config::text as avatar_config, created_at from student_profiles where user_id = :u""",
				"u", subject.userId()));
		ExportRows.putIfAny(data, "loginCodes", ExportRows.list(this.jdbc, """
				select id, school_id, code_type, created_at, expires_at, revoked_at, last_used_at
				from student_login_codes where student_id = :u order by created_at, id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "staffMemberships", ExportRows.list(this.jdbc, """
				select id, school_id, staff_type, job_title, employee_number, status, started_on, ended_on, created_at
				from school_staff where user_id = :u order by created_at, id""", "u", subject.userId()));
		ExportRows.putIfAny(data, "teacherProfile", ExportRows.list(this.jdbc, """
				select bio, years_experience, created_at from teacher_profiles where user_id = :u""", "u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		Timestamp now = Timestamp.from(this.clock.instant());
		LocalDate today = this.clock.instant().atZone(ZoneOffset.UTC).toLocalDate();

		// students: codes deleted, memberships stripped and ended, the profile emptied
		any |= this.jdbc.sql("delete from student_login_codes where student_id = :u and not (school_id = any(:held))")
			.param("u", id)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update school_students set student_number = null, external_ref = null, left_reason = null, admission_on = null,
				       status = case when status in ('PENDING', 'ACTIVE') then 'WITHDRAWN' else status end,
				       left_on = case when status in ('PENDING', 'ACTIVE') then :today else left_on end,
				       updated_at = :now, version = version + 1
				where student_id = :u and not (school_id = any(:held))
				  and (student_number is not null or external_ref is not null or left_reason is not null or admission_on is not null
				       or status in ('PENDING', 'ACTIVE'))""")
			.param("u", id)
			.param("held", held)
			.param("now", now)
			.param("today", java.sql.Date.valueOf(today))
			.update() > 0;
		any |= this.jdbc.sql("""
				update student_profiles set avatar_config = null, learning_language_code = null
				where user_id = :u and (avatar_config is not null or learning_language_code is not null)""")
			.param("u", id)
			.update() > 0;
		boolean studentHeld = this.jdbc.sql("""
				select exists (select 1 from school_students where student_id = :u and school_id = any(:held)
				                 and (student_number is not null or external_ref is not null or left_reason is not null))
				    or exists (select 1 from student_login_codes where student_id = :u and school_id = any(:held))""")
			.param("u", id)
			.param("held", held)
			.query(Boolean.class)
			.single();
		if (studentHeld) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}

		// staff: stripped and ended, unless an administrative role is still active
		boolean isStaff = this.jdbc.sql("select exists (select 1 from school_staff where user_id = :u)")
			.param("u", id)
			.query(Boolean.class)
			.single();
		if (isStaff) {
			if (!this.roles.activeGrants(id).isEmpty()) {
				kept.add(RetainedReason.ACTIVE_ROLE);
			}
			else {
				any |= this.jdbc.sql("""
						update school_staff set job_title = null, employee_number = null, external_ref = null,
						       status = case when status in ('INVITED', 'ACTIVE', 'SUSPENDED') then 'FORMER' else status end,
						       ended_on = case when status in ('INVITED', 'ACTIVE', 'SUSPENDED') then coalesce(ended_on, :today) else ended_on end,
						       updated_at = :now, version = version + 1
						where user_id = :u and not (school_id = any(:held))
						  and (job_title is not null or employee_number is not null or external_ref is not null
						       or status in ('INVITED', 'ACTIVE', 'SUSPENDED'))""")
					.param("u", id)
					.param("held", held)
					.param("now", now)
					.param("today", java.sql.Date.valueOf(today))
					.update() > 0;
				if (this.jdbc.sql("""
						select exists (select 1 from school_staff where user_id = :u and school_id = any(:held)
						                 and (job_title is not null or employee_number is not null or external_ref is not null))""")
					.param("u", id)
					.param("held", held)
					.query(Boolean.class)
					.single()) {
					kept.add(RetainedReason.LEGAL_HOLD);
				}
			}
		}
		any |= this.jdbc.sql("""
				update teacher_profiles set bio = null, years_experience = null
				where user_id = :u and (bio is not null or years_experience is not null)""")
			.param("u", id)
			.update() > 0;
		if (!any && !kept.isEmpty()) {
			return ErasureResult.retained(kept);
		}
		return ErasureResult.of(any, kept);
	}

}
