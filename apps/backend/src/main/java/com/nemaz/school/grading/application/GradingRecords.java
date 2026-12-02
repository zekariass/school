package com.nemaz.school.grading.application;

import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The one place that removes a student's marks for good: their results (with the rubric scores, which cascade), period grades and quiz attempts (with their answers, which cascade).
 * Used by the data-subject erasure ({@link GradingDataSubject}) and by the retention purge ({@link GradingRetention}); both call it
 * inside a transaction that already read the legal holds under the shared hold lock and name the schools they must leave alone.
 */
@Component
class GradingRecords {

	private final JdbcClient jdbc;

	GradingRecords(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** True when the student has marks in a school that is not skipped. */
	boolean has(UUID studentId, UUID onlySchool, Set<UUID> skipSchools) {
		return this.jdbc.sql("""
				select exists (select 1 from assessment_results where student_id = :student and not (school_id = any(:skip))
				                 and (cast(:only as uuid) is null or school_id = :only))
				    or exists (select 1 from period_grades where student_id = :student and not (school_id = any(:skip))
				                 and (cast(:only as uuid) is null or school_id = :only))
				    or exists (select 1 from quiz_attempts where student_id = :student and not (school_id = any(:skip))
				                 and (cast(:only as uuid) is null or school_id = :only))""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skipSchools.toArray(UUID[]::new))
			.query(Boolean.class)
			.single();
	}

	/** Deletes the student's results and period grades in the schools that are not skipped (all schools, or only one). */
	void erase(UUID studentId, UUID onlySchool, Set<UUID> skipSchools) {
		UUID[] skip = skipSchools.toArray(UUID[]::new);
		this.jdbc.sql("""
				delete from assessment_results where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
		this.jdbc.sql("""
				delete from period_grades where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
		// the quiz attempts (M18b); their answers go with them (on delete cascade)
		this.jdbc.sql("""
				delete from quiz_attempts where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
	}

}
