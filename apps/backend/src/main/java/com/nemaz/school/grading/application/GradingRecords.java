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
				    or exists (select 1 from period_results where student_id = :student and not (school_id = any(:skip))
				                 and (cast(:only as uuid) is null or school_id = :only))
				    or exists (select 1 from quiz_attempts where student_id = :student and not (school_id = any(:skip))
				                 and (cast(:only as uuid) is null or school_id = :only))
				    or exists (select 1 from exam_accommodations where student_id = :student and not (school_id = any(:skip))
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
		// the quiz attempts (M18b); their answers and integrity signals (M42) go with them (on delete cascade)
		this.jdbc.sql("""
				delete from quiz_attempts where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
		// t1 exams (M42): the extra time given to the student, with its reason code
		this.jdbc.sql("""
				delete from exam_accommodations where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
		// t1 marklists (M40): the period results and the proposed changes (mutable) go with the marks; the ledger of applied amendments
		// (append-only) is kept, see hasAmendments and GradingRetention
		this.jdbc.sql("""
				delete from period_results where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
		this.jdbc.sql("""
				delete from result_amendment_requests where student_id = :student and not (school_id = any(:skip))
				  and (cast(:only as uuid) is null or school_id = :only)""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skip)
			.update();
	}

	/** True when the ledger of applied amendments holds rows of the student in a school that is not skipped. */
	boolean hasAmendments(UUID studentId, UUID onlySchool, Set<UUID> skipSchools) {
		return this.jdbc.sql("""
				select exists (select 1 from result_amendments where student_id = :student and not (school_id = any(:skip))
				                 and (cast(:only as uuid) is null or school_id = :only))""")
			.param("student", studentId)
			.param("only", onlySchool)
			.param("skip", skipSchools.toArray(UUID[]::new))
			.query(Boolean.class)
			.single();
	}

	/**
	 * Deletes the student's applied amendments in one school. The ledger ({@code result_amendments}) refuses every delete of the
	 * runtime role: the SECURITY DEFINER function {@code purge_result_amendments} (U-52) deletes them; only {@link GradingRetention}
	 * calls this.
	 */
	void purgeAmendments(UUID studentId, UUID schoolId) {
		this.jdbc.sql("select purge_result_amendments(:student, :school)")
			.param("student", studentId)
			.param("school", schoolId)
			.query(Integer.class)
			.single();
	}

}
