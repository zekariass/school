package com.nemaz.school.assignments.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.assignments.AssignmentMarks;
import com.nemaz.school.assignments.AssignmentStudentMark;
import com.nemaz.school.common.persistence.Rows;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The group marks as one result per student (the {@link AssignmentMarks} port of the gradebook link): every ACTIVE member of a marked
 * group of the assignment gets the group's score, or the teacher's adjusted score for them. A caller authorizes before asking: this
 * port is for the module that owns the assessment, never for a client.
 */
@Component
@Transactional(readOnly = true)
class GroupMarksPort implements AssignmentMarks {

	private final JdbcClient jdbc;

	GroupMarksPort(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public List<AssignmentStudentMark> studentMarks(UUID assignmentId) {
		return this.jdbc.sql("""
				select gm.student_id, gm.group_id, coalesce(adj.score, m.score) as score, adj.score is not null as adjusted
				from assignment_group_marks m
				join assignments a on a.id = m.assignment_id and a.group_work
				join assignment_group_members gm on gm.group_id = m.group_id
				join class_students cs on cs.class_id = a.class_id and cs.student_id = gm.student_id and cs.status = 'ACTIVE'
				left join assignment_group_mark_adjustments adj on adj.group_id = gm.group_id and adj.student_id = gm.student_id
				where m.assignment_id = :a order by gm.student_id""")
			.param("a", assignmentId)
			.query((rs, i) -> new AssignmentStudentMark(Rows.uuid(rs, "student_id"), Rows.uuid(rs, "group_id"), rs.getBigDecimal("score"),
					rs.getBoolean("adjusted")))
			.list();
	}

}
