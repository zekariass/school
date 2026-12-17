package com.nemaz.school.assignments;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/** What the module that owns assessments asks of an assignment to link it (the M18 link). It never reads the assignment tables. */
public interface AssignmentGradebookSource {

	/**
	 * The assignment for one of its reviewing teachers, with the refusals of the assignment endpoints (404 for who cannot see the
	 * school or the assignment, 403 {@code assignments.feature_disabled|not_allowed}). With {@code lock} the assignment's grades
	 * cannot change until the caller's transaction ends, so a link never misses a mark given at the same moment.
	 */
	GradebookAssignment reviewable(CurrentUser user, UUID schoolId, UUID assignmentId, boolean lock);

	/** The grades the assignment holds now, one per ACTIVE student who has one (SCORE, MISSING or EXCUSED). */
	List<AssignmentGradeChange> currentGrades(UUID assignmentId);

}
