package com.nemaz.school.assignments.application;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentGradeChange;
import com.nemaz.school.assignments.AssignmentGradebookSource;
import com.nemaz.school.assignments.AssignmentMarks;
import com.nemaz.school.assignments.GradebookAssignment;
import com.nemaz.school.assignments.application.AssignmentModels.AssignmentStatus;
import com.nemaz.school.assignments.application.AssignmentRows.AssignmentRow;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The {@link AssignmentGradebookSource} port: the module's own access rules and grades, for the module that owns assessments. */
@Component
class GradebookSourcePort implements AssignmentGradebookSource {

	private final JdbcClient jdbc;

	private final AssignmentAccess access;

	private final AssignmentQueries assignments;

	private final AssignmentMarks marks;

	GradebookSourcePort(JdbcClient jdbc, AssignmentAccess access, AssignmentQueries assignments, AssignmentMarks marks) {
		this.jdbc = jdbc;
		this.access = access;
		this.assignments = assignments;
		this.marks = marks;
	}

	@Override
	@Transactional
	public GradebookAssignment reviewable(CurrentUser user, UUID schoolId, UUID assignmentId, boolean lock) {
		this.access.requireSchool(user, schoolId);
		AssignmentRow a = this.assignments.requireReviewer(user, schoolId, assignmentId);
		if (lock) {
			// conflicts with the "for share" of every grade change (GradebookFlow), not with the inserts that only reference the row
			this.jdbc.sql("select 1 from assignments where id = :id for no key update").param("id", a.id()).query(Integer.class).single();
			a = this.assignments.raw(a.id()).orElseThrow();
		}
		return new GradebookAssignment(a.id(), a.schoolId(), a.classId(), a.subjectId(), a.academicPeriodId(), a.title(),
				a.status() == AssignmentStatus.ARCHIVED, a.groupWork());
	}

	@Override
	@Transactional(readOnly = true)
	public List<AssignmentGradeChange> currentGrades(UUID assignmentId) {
		List<AssignmentGradeChange> grades = new ArrayList<>();
		this.marks.studentMarks(assignmentId).forEach((m) -> grades.add(AssignmentGradeChange.score(m.studentId(), m.score())));
		grades.addAll(this.jdbc.sql("""
				select l.student_id, l.status from (
				  select distinct on (s.student_id) s.student_id, s.status from assignment_submissions s
				  where s.assignment_id = :a and s.student_id is not null order by s.student_id, s.attempt_number desc) l
				join assignments a on a.id = :a and not a.group_work
				join class_students cs on cs.class_id = a.class_id and cs.student_id = l.student_id and cs.status = 'ACTIVE'
				where l.status in ('MISSING', 'EXCUSED') order by l.student_id""")
			.param("a", assignmentId)
			.query((rs, i) -> AssignmentGradeChange.of(Rows.uuid(rs, "student_id"), AssignmentGradeChange.Kind.valueOf(rs.getString("status"))))
			.list());
		return grades;
	}

}
