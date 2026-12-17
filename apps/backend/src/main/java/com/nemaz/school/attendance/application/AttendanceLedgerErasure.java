package com.nemaz.school.attendance.application;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * M21b: the one place where the append-only QR check-in ledgers of a <b>student</b> are deleted, for the data-subject erasure of
 * {@link AttendanceDataSubject} (the escape hatch is transaction-local and opens only inside the caller's transaction; U-38 (1)).
 * A staff member's check-ins are never deleted here (the school's attendance record of an employee is kept, see the hook).
 */
@Component
class AttendanceLedgerErasure {

	private final JdbcClient jdbc;

	AttendanceLedgerErasure(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Deletes the removals and the check-ins of the student's rows outside the held schools; returns how many check-ins went. */
	int deleteStudentCheckins(UUID studentId, UUID[] heldSchools) {
		this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query().listOfRows();
		this.jdbc.sql("""
				delete from attendance_checkin_removals where checkin_id in (
				  select id from attendance_checkins where student_id = :u and not (school_id = any(:held)))""")
			.param("u", studentId)
			.param("held", heldSchools)
			.update();
		return this.jdbc.sql("delete from attendance_checkins where student_id = :u and not (school_id = any(:held))")
			.param("u", studentId)
			.param("held", heldSchools)
			.update();
	}

}
