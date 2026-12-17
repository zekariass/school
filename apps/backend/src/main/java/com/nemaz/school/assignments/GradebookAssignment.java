package com.nemaz.school.assignments;

import java.util.UUID;

/** An assignment as the gradebook link needs it. */
public record GradebookAssignment(UUID id, UUID schoolId, UUID classId, UUID subjectId, UUID academicPeriodId, String title,
		boolean archived, boolean groupWork) {

	@Override
	public String toString() {
		return "GradebookAssignment[" + this.id + "]";
	}

}
