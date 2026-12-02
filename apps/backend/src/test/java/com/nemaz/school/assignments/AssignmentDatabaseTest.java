package com.nemaz.school.assignments;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;

import org.junit.jupiter.api.Test;

import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database guarantees whatever the services do: tenants cannot mix, an attempt number and an operation id are used once, the checks hold. */
@IntegrationTest
class AssignmentDatabaseTest extends AssignmentTestSupport {

	private UUID insertAssignment(UUID school, UUID classId, String extraColumns, String extraValues) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into assignments (id, school_id, class_id, created_by, assignment_type, title, status, published_at" + extraColumns
				+ ") values (?, ?, ?, ?, 'HOMEWORK', 'T', 'PUBLISHED', now()" + extraValues + ")", id, school, classId, this.personas.platformAdmin().userId());
		return id;
	}

	@Test
	void rowsCannotPointIntoAnotherTenant() throws Exception {
		Pf p = fixture("db-tenant");
		// an assignment of school B for a class of this school
		assertThatThrownBy(() -> insertAssignment(p.schoolB(), p.classId(), "", "")).isInstanceOf(DataIntegrityViolationException.class);
		// a subject of another school
		UUID foreignSubject = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, 'Other', 'OT')", foreignSubject, p.schoolB());
		assertThatThrownBy(() -> this.jdbc.update("""
				insert into assignments (id, school_id, class_id, subject_id, created_by, assignment_type, title, status, published_at)
				values (?, ?, ?, ?, ?, 'HOMEWORK', 'T', 'PUBLISHED', now())""", Ids.newId(), p.schoolId(), p.classId(), foreignSubject,
				this.personas.platformAdmin().userId())).isInstanceOf(DataIntegrityViolationException.class);
		// a submission whose school is not its assignment's, a target of another school
		UUID a = insertAssignment(p.schoolId(), p.classId(), "", "");
		assertThatThrownBy(() -> this.jdbc.update("insert into assignment_submissions (id, assignment_id, school_id, student_id) values (?, ?, ?, ?)", Ids.newId(), a,
				p.schoolB(), p.s1())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into assignment_targets (assignment_id, student_id, school_id) values (?, ?, ?)", a, p.s1(), p.schoolB()))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anAttemptNumberAndAnOperationIdAreUsedOnce() {
		Pf p = pf("db-attempt");
		UUID a = insertAssignment(p.schoolId(), p.classId(), "", "");
		UUID op = Ids.newId();
		this.jdbc.update("insert into assignment_submissions (id, assignment_id, school_id, student_id, attempt_number, client_op_id) values (?, ?, ?, ?, 1, ?)", Ids.newId(), a,
				p.schoolId(), p.s1(), op);
		assertThatThrownBy(() -> this.jdbc.update(
				"insert into assignment_submissions (id, assignment_id, school_id, student_id, attempt_number) values (?, ?, ?, ?, 1)", Ids.newId(), a, p.schoolId(), p.s1()))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(
				"insert into assignment_submissions (id, assignment_id, school_id, student_id, attempt_number, client_op_id) values (?, ?, ?, ?, 2, ?)", Ids.newId(), a,
				p.schoolId(), p.s1(), op)).isInstanceOf(DataIntegrityViolationException.class);
		// the same id for another student or another assignment is a different operation
		this.jdbc.update("insert into assignment_submissions (id, assignment_id, school_id, student_id, attempt_number, client_op_id) values (?, ?, ?, ?, 1, ?)", Ids.newId(), a,
				p.schoolId(), p.s2(), op);
	}

	@Test
	void theChecksHold() {
		Pf p = pf("db-check");
		UUID admin = this.personas.platformAdmin().userId();
		for (String bad : new String[] { "late_until = now()", "max_attempts = 0", "max_attempts = 11", "submission_types = '{}'", "submission_types = '{VIDEO}'",
				"status = 'SCHEDULED', publish_at = null", "status = 'PUBLISHED', published_at = null", "title = ''", "assignment_type = 'QUIZ'" }) {
			UUID id = insertAssignment(p.schoolId(), p.classId(), "", "");
			assertThatThrownBy(() -> this.jdbc.update("update assignments set " + bad + " where id = ?", id)).as(bad).isInstanceOf(DataIntegrityViolationException.class);
		}
		UUID a = insertAssignment(p.schoolId(), p.classId(), "", "");
		for (String bad : new String[] { "status = 'SUBMITTED', submitted_at = null", "status = 'RETURNED', returned_at = null, submitted_at = now()",
				"status = 'MISSING', marked_by = null", "status = 'DONE'", "attempt_number = 0" }) {
			UUID s = Ids.newId();
			this.jdbc.update("insert into assignment_submissions (id, assignment_id, school_id, student_id) values (?, ?, ?, ?)", s, a, p.schoolId(), p.s3());
			assertThatThrownBy(() -> this.jdbc.update("update assignment_submissions set " + bad + " where id = ?", s)).as(bad)
				.isInstanceOf(DataIntegrityViolationException.class);
			this.jdbc.update("delete from assignment_submissions where id = ?", s);
		}
		assertThat(admin).isNotNull();
	}

	@Test
	void deletingAnAssignmentTakesItsTargetsAndAttachmentsAlong() throws Exception {
		Pf p = fixture("db-cascade");
		UUID a = assignment(p, "mode", "DRAFT", "targetStudentIds", java.util.List.of(p.s1(), p.s2()));
		UUID sheet = assignmentPdf(p.lead(), p.schoolId());
		call(org.springframework.http.HttpMethod.PATCH, one(p, a), p.lead(), body("mediaIds", java.util.List.of(sheet)), 200);
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_targets where assignment_id = ?", Integer.class, a)).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_attachments where assignment_id = ?", Integer.class, a)).isEqualTo(1);
		this.jdbc.update("delete from assignments where id = ?", a);
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_targets where assignment_id = ?", Integer.class, a)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from assignment_attachments where assignment_id = ?", Integer.class, a)).isZero();
	}

}
