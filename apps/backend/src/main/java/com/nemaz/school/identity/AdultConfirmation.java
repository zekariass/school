package com.nemaz.school.identity;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * <b>Is this account a verified adult?</b> (Database_Design §4.27, Messaging_Rules R14, Spec_Review D36). The question the tutor
 * directory and the tutor inquiry ask before anything else; a "no" never says why.
 * <p>
 * {@code users.adult_confirmed_at} is derived by the database (the trigger function {@code refresh_adult_confirmation}): set when the
 * account is a plain, not deleted account that is not and never was a student profile, is not a known minor, and either has a
 * verified phone with a date of birth showing 18 or over, or holds an ACTIVE, not custody-restricted guardian link that a school
 * verified for a relationship that implies an adult ({@link #RELATIONSHIPS_SETTING}, within {@link #RELATIONSHIPS_FLOOR}); cleared at once when that stops being true (each refresh locks the person's row first). This check requires the column
 * <em>and</em> the live floor (an ACTIVE, plain, not deleted account, no student profile now or ever, no known date of birth under 18 on
 * today's date) <em>and</em> the basis, read again now, so a stale value never lets anybody in.
 */
public interface AdultConfirmation {

	/** The platform setting of the guardian relationships that confirm an adult (basis b). */
	String RELATIONSHIPS_SETTING = "tutor_inquiry.adult_relationships";

	/** The safety floor of that setting: relationships that imply an adult. Never a sibling, an aunt or uncle, or another relative. */
	Set<String> RELATIONSHIPS_FLOOR = Set.of("MOTHER", "FATHER", "LEGAL_GUARDIAN", "GRANDPARENT");

	/** The relationships in force: the setting, within the floor (never empty: the default when nothing valid is left). */
	List<String> adultRelationships();

	boolean isVerifiedAdult(UUID userId);

	/** Is the account a student profile (now or ever) or a managed (school-created) account? A child: never in contact with a tutor. */
	boolean isChildAccount(UUID userId);

}
