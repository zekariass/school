package com.nemaz.school.guardians;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What a module that serves families (the tutor marketplace's learners, M44) may read about a child the adult is linked to, and
 * nothing more: the first name, the school grade, the age in completed years and whether the child is under 18. It answers only
 * through a live link that allows <b>booking and paying</b> ({@link GuardianPermission#BOOK_AND_PAY} on an ACTIVE, not
 * custody-restricted link), read on every call, so a revoked or restricted link, or one whose flag is off, stops working on the next
 * request; the caller keeps the child's id and nothing else, <b>never a copy of the name or the grade</b>.
 * <p>
 * The age and the minor flag are computed here from the child's <em>full</em> date of birth (never cut to a month first); a child
 * with no known date of birth is a minor. The grade is the grade level of the child's ACTIVE class in the school that verified the link,
 * and nothing from any other school. It never returns a surname, photo, school, class or date of birth.
 */
public interface LinkedChildren {

	/** What may be read about one linked child. {@code gradeName} and {@code ageYears} are null when the records have none. */
	record ChildBasics(UUID studentId, String givenName, String gradeName, Integer ageYears, boolean minor) {
	}

	/** The child's basics when the adult holds a live link that allows booking and paying; empty otherwise (an unknown child included). */
	Optional<ChildBasics> basics(UUID adultUserId, UUID studentId);

	/** The basics of every child the adult may book for through a live link (the picker of "add a linked child"). */
	List<ChildBasics> children(UUID adultUserId);

}
