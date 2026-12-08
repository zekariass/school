package com.nemaz.school.assignments;

import java.util.List;
import java.util.UUID;

/**
 * The marks a teacher gave to the groups of a group assignment, as one result per student: the port the gradebook link of M18 reads
 * (the module that owns assessments never reads the group tables). Students and guardians do not read marks through this port, and
 * the marks never reach an event, an audit row or a notification.
 */
public interface AssignmentMarks {

	/**
	 * One entry per student who is an ACTIVE member of a marked group of the assignment (the group's score, or their adjusted score),
	 * in no particular order. Empty for an assignment that is not a group assignment or has no marks.
	 */
	List<AssignmentStudentMark> studentMarks(UUID assignmentId);

}
