package com.nemaz.school.people.application;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.SchoolRecordHolders;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * t6 governance (M21a): the schools where a person is or was staff or a student, in any status (a former student's records are
 * still the school's). Each of them approves an erasure of the person, and a legal hold on any of them holds it. The people
 * module's own export and erase hook is M21b (it is on the pending list).
 */
@Component
class PeopleSchoolRecords implements SchoolRecordHolders {

	private final JdbcClient jdbc;

	PeopleSchoolRecords(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Set<UUID> schoolsHoldingRecordsOf(UUID userId) {
		return new HashSet<>(this.jdbc.sql("""
				select school_id from school_students where student_id = :id
				union
				select school_id from school_staff where user_id = :id""")
			.param("id", userId)
			.query(UUID.class)
			.list());
	}

}
