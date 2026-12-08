package com.nemaz.school.assignments;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One student's mark of a group assignment as the gradebook link receives it: the group's mark, or the teacher's adjustment for this
 * student ({@code adjusted}). One entry per student, never one per group, so that M18 can write one result per student. The score
 * has no scale here; the gradebook's assessment decides its maximum.
 */
public record AssignmentStudentMark(UUID studentId, UUID groupId, BigDecimal score, boolean adjusted) {

	@Override
	public String toString() {
		return "AssignmentStudentMark[adjusted=" + this.adjusted + "]";
	}

}
