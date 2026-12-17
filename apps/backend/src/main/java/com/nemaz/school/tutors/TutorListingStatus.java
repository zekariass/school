package com.nemaz.school.tutors;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Whether a tutor is in the directory right now: the one answer other modules (the inquiry and messaging module of M27 part A) use
 * before they let a family contact a tutor. Read live from the same SQL that decides what the directory shows
 * ({@code TutorDirectoryAccess.VISIBLE}), so the search, the profile and this port can never disagree.
 * <p>
 * A tutor is <b>contactable</b> only while all of these hold: the directory is on in the tutor's country; the account is ACTIVE and
 * plain; the tutor is VERIFIED (not suspended); the listing is approved ({@code LISTED}, for the current text and photo); and the
 * listing subscription is in force: a trial, a paid period, or the grace after a missed payment (the grace length is a platform
 * setting). A lapsed subscription (EXPIRED) is not contactable, and paying again makes the tutor contactable again at once, without a
 * new review unless the text or photo changed. Whether the tutor is <em>accepting</em> learners is not part of it: that is the
 * inquiry module's rule ({@code tutor_profiles.accepting_learners}).
 * <p>
 * It says nothing about who is asking; the asker's own rules (a verified adult, never a student) are the caller's.
 * {@link TutorListingChanged} tells subscribers when the answer may have changed.
 */
public interface TutorListingStatus {

	/** Whether the tutor is in the directory now. An unknown id is not contactable. */
	boolean isContactable(UUID tutorId);

	/** The subset of the given tutors that are contactable now (one query), for lists. */
	Set<UUID> contactable(Collection<UUID> tutorIds);

}
