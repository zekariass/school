package com.nemaz.school.attendance.application;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * M21b: the one place where the append-only QR check-in ledgers of a <b>student</b> are deleted, for the data-subject erasure of
 * {@link AttendanceDataSubject} (U-38 (1)). The runtime role cannot delete from the ledgers: the database function
 * {@code purge_attendance_checkins} (SECURITY DEFINER, U-52) opens the retention hatch for its own statements only.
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
		// attendance_checkin_removals of those check-ins first, then attendance_checkins, in the function
		return this.jdbc.sql("select purge_attendance_checkins(:u, :held)")
			.param("u", studentId)
			.param("held", heldSchools)
			.query(Integer.class)
			.single();
	}

}
