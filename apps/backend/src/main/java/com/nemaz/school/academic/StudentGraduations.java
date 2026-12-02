package com.nemaz.school.academic;

import java.util.Collection;
import java.util.UUID;

/**
 * What the year-end rollover asks of the people module (which implements it, so that academic does not depend on it): end the
 * school enrollment of students who finished the final grade. Joins the caller's transaction; the caller has checked the
 * permission and ends the class memberships itself.
 */
public interface StudentGraduations {

	/**
	 * Marks the ACTIVE enrollments of the students GRADUATED (with the date), revokes their login codes, signs the account out
	 * when no other enrollment is live and publishes {@code people.StudentGraduated}. Students who are not ACTIVE are skipped
	 * (so a repeat changes nothing). Returns how many were graduated now.
	 */
	int graduate(UUID schoolId, Collection<UUID> studentIds, UUID actorId);

}
