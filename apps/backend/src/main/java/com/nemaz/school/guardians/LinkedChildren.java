package com.nemaz.school.guardians;

import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What a module that serves families (the tutor marketplace's learners, M44) may read about a child the adult is linked to, and
 * nothing more: the first name, the school grade and the month of birth (to derive an age band). It answers only through an ACTIVE,
 * not custody-restricted link (the same rule as {@link GuardianAccess}) and reads the database on every call, so a revoked or
 * restricted link stops working on the next request; the caller keeps the child's id and nothing else, <b>never a copy of the name or
 * the grade</b>.
 * <p>
 * It never returns a surname, a photo, a school, a class, a phone number, an address, a gender or a full date of birth.
 */
public interface LinkedChildren {

	/** What may be read about one linked child. {@code gradeName} and {@code birth} are null when the school record has none. */
	record ChildBasics(UUID studentId, String givenName, String gradeName, YearMonth birth) {
	}

	/** The child's basics when the adult holds a live link to the child; empty otherwise (an unknown child included). */
	Optional<ChildBasics> basics(UUID adultUserId, UUID studentId);

	/** The basics of every child the adult is linked to through a live link (the picker of "add a linked child"). */
	List<ChildBasics> children(UUID adultUserId);

}
