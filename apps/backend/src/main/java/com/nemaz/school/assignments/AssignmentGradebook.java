package com.nemaz.school.assignments;

import java.util.List;
import java.util.UUID;

/**
 * What the assignments module tells the gradebook (the SPI of the M18 link, implemented by the module that owns assessments). Every
 * call runs <b>in the assignment's own transaction</b> and may refuse with a 409: when the marks of the linked assessment are
 * published or finalised, the change that would have altered them is rolled back as a whole, never applied on one side only. The
 * caller has authorized the person as a reviewer of the assignment. For an assignment that does not count in the gradebook every
 * call does nothing.
 */
public interface AssignmentGradebook {

	/** True while the assignment counts in the gradebook (it is linked to an assessment). */
	boolean counts(UUID assignmentId);

	/**
	 * The assignment's grades of these students changed. A change the gradebook already holds is no change (it is never refused);
	 * students who are no longer ACTIVE in the class keep what they have.
	 */
	void gradesChanged(UUID actorId, UUID assignmentId, List<AssignmentGradeChange> changes);

	/** The assignment got a new title: an assessment made from it follows while its marks are open. */
	void renamed(UUID assignmentId, String title);

	/**
	 * The assignment is about to be deleted. Marks are never destroyed: an assessment made from the assignment that holds none is
	 * removed with it, any other one stays in the gradebook on its own.
	 */
	void deleting(UUID assignmentId);

}
