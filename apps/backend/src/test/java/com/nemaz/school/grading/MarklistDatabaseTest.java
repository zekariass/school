package com.nemaz.school.grading;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** The guarantees of the M40 tables that live in the database: states and times that must agree, two people, and tenant isolation. */
@IntegrationTest
class MarklistDatabaseTest extends MarklistTestSupport {

	@Test
	void statesTimesAndPeopleAgree() throws Exception {
		G g = g("mdb1");
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		// a plan is LOCKED exactly when it has a lock time
		assertThat(catchThrowable(() -> this.jdbc.update("update assessment_plans set status = 'LOCKED' where id = ?", plan))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("update assessment_plans set locked_at = now() where id = ?", plan))).isNotNull();
		// a weight is positive and at most 100, a drop count at most 10
		assertThat(catchThrowable(() -> this.jdbc.update("update assessment_plan_components set weight_pct = 0 where plan_id = ?", plan))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("update assessment_plan_components set weight_pct = 100.01 where plan_id = ?", plan))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("update assessment_plan_components set drop_lowest_n = 11 where plan_id = ?", plan))).isNotNull();
		// one plan per class, subject and period
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into assessment_plans (school_id, class_id, subject_id, academic_period_id, created_by) values (?, ?, ?, ?, ?)""", g.schoolId(), g.class1A(), g.maths(),
				g.period1(), g.leadId()))).isNotNull();
		UUID marklist = openMarklist(g, g.class1A(), g.maths(), g.period1(), g.lead());
		// a marklist is PUBLISHED exactly when it has a publication time; the approver is not the submitter
		assertThat(catchThrowable(() -> this.jdbc.update("update subject_marklists set status = 'PUBLISHED' where id = ?", marklist))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("update subject_marklists set published_at = now() where id = ?", marklist))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("update subject_marklists set submitted_by = ?, approved_by = ? where id = ?", g.leadId(), g.leadId(), marklist))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("update subject_marklists set status = 'ARCHIVED' where id = ?", marklist))).isNotNull();
		// a rank is within the size of the ranked group, and both are set or both are null
		UUID student = g.a1();
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into period_results (school_id, student_id, class_id, academic_period_id, class_rank, class_size) values (?, ?, ?, ?, 3, 2)""", g.schoolId(), student,
				g.class1A(), g.period1()))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into period_results (school_id, student_id, class_id, academic_period_id, class_rank) values (?, ?, ?, ?, 1)""", g.schoolId(), student, g.class1A(),
				g.period1()))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into period_results (school_id, student_id, class_id, academic_period_id, promotion_decision) values (?, ?, ?, ?, 'MAYBE')""", g.schoolId(), student,
				g.class1A(), g.period1()))).isNotNull();
		// a proposal is decided by somebody else, and is PENDING exactly while nobody decided it
		UUID assessment = linked(g, g.class1A(), g.maths(), g.period1(), componentOf(plan(g, g.class1A(), plan, g.lead()), 0), "Exam", 100, g.lead());
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into result_amendment_requests (school_id, marklist_id, student_id, target_type, assessment_id, new_score, reason_code, requested_by, status, decided_by, decided_at)
				values (?, ?, ?, 'RESULT', ?, 50, 'OTHER', ?, 'APPROVED', ?, now())""", g.schoolId(), marklist, student, assessment, g.leadId(), g.leadId()))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into result_amendment_requests (school_id, marklist_id, student_id, target_type, assessment_id, new_score, reason_code, requested_by, status)
				values (?, ?, ?, 'RESULT', ?, 50, 'OTHER', ?, 'APPROVED')""", g.schoolId(), marklist, student, assessment, g.leadId()))).isNotNull();
		// a RESULT proposal names an assessment and a PERIOD_GRADE one a period grade
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into result_amendment_requests (school_id, marklist_id, student_id, target_type, new_score, reason_code, requested_by) values (?, ?, ?, 'RESULT', 50, 'OTHER', ?)""",
				g.schoolId(), marklist, student, g.leadId()))).isNotNull();
		// the ledger names two different people and exactly one target
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into result_amendments (school_id, marklist_id, student_id, request_id, target_type, assessment_result_id, reason_code, amended_by, approved_by)
				values (?, ?, ?, ?, 'RESULT', ?, 'OTHER', ?, ?)""", g.schoolId(), marklist, student, Ids.newId(), Ids.newId(), g.leadId(), g.leadId()))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into result_amendments (school_id, marklist_id, student_id, request_id, target_type, reason_code, amended_by, approved_by)
				values (?, ?, ?, ?, 'RESULT', 'OTHER', ?, ?)""", g.schoolId(), marklist, student, Ids.newId(), g.leadId(), g.admin().userId()))).isNotNull();
	}

	@Test
	void everythingStaysInItsSchool() throws Exception {
		G g = g("mdb2");
		G other = g("mdb2-other");
		// a plan, a marklist or a result of one school cannot point at the class, subject, period or plan of another
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into assessment_plans (school_id, class_id, subject_id, academic_period_id, created_by) values (?, ?, ?, ?, ?)""", g.schoolId(), other.class1A(), g.maths(),
				g.period1(), g.leadId()))).isNotNull();
		UUID plan = activePlan(g, g.class1A(), g.maths(), g.period1(), g.lead(), comp("Exam", "FINAL", 100, 100, 0));
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into assessment_plan_components (plan_id, school_id, name, component_type, weight_pct, max_score) values (?, ?, 'X', 'FINAL', 10, 10)""", plan,
				other.schoolId()))).isNotNull();
		assertThat(catchThrowable(() -> this.jdbc.update("""
				insert into subject_marklists (school_id, class_id, subject_id, academic_period_id, assessment_plan_id) values (?, ?, ?, ?, ?)""", other.schoolId(), other.class1A(),
				other.maths(), other.period1(), plan))).isNotNull();
		UUID exam = assessment(other, other.class1A(), other.maths(), other.period1(), "Exam", 10, null, other.lead());
		UUID component = UUID.fromString(this.jdbc.queryForObject("select id::text from assessment_plan_components where plan_id = ?", String.class, plan));
		assertThat(catchThrowable(() -> this.jdbc.update("update assessments set assessment_plan_component_id = ? where id = ?", component, exam))).isNotNull();
		// the API says 404 for another school's plan and marklist
		assertThat(statusOf(org.springframework.http.HttpMethod.GET, plans(g, g.class1A()) + "/" + plan, other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(org.springframework.http.HttpMethod.GET, plans(other, other.class1A()) + "/" + plan, other.admin(), null)).isEqualTo(404);
	}

}
