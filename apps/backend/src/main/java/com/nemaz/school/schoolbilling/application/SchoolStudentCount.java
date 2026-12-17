package com.nemaz.school.schoolbilling.application;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * How many students a school is priced for (M31): its enrolments ({@code school_students}) with status {@code ACTIVE} at the moment of
 * the quote or the invoice. PENDING (not admitted yet), TRANSFERRED, GRADUATED and WITHDRAWN are not counted, and a student counts once
 * per school (a unique index allows one live enrolment). Read live; the invoice keeps the number it was issued for. A count, nothing
 * about any student.
 */
@Component
class SchoolStudentCount {

	private final JdbcClient jdbc;

	SchoolStudentCount(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	int active(UUID schoolId) {
		Integer n = this.jdbc.sql("select count(*) from school_students where school_id = :school and status = 'ACTIVE'")
			.param("school", schoolId)
			.query(Integer.class)
			.single();
		return (n != null) ? n : 0;
	}

}
