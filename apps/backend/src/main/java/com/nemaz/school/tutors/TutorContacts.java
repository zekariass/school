package com.nemaz.school.tutors;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What the tutor inquiry of the messaging module (M27a, Messaging_Rules R14) asks the tutors module, in one place. Every answer is
 * live (read on each call), denies by default and never says why.
 */
public interface TutorContacts {

	/** A tutor an adult may contact now: their country (the inquirer's own) and the subject names of the listing. */
	record Contactable(UUID tutorId, String countryCode, List<String> subjects) {
	}

	/**
	 * The directory country of an adult who may contact tutors now: a verified adult ({@code users.adult_confirmed_at} and the live
	 * floor), not a child account, with the directory on in their country. Empty otherwise.
	 */
	Optional<String> inquirerCountry(UUID userId);

	/** A student profile (now or ever) or a managed account: such an account has no directory and no inquiry (404 everywhere). */
	boolean isChildAccount(UUID userId);

	/**
	 * The tutor as the adult of {@code inquirerCountry} may contact them now: the listing is live ({@link TutorListingStatus}), in the
	 * same country, the directory is on there, the tutor accepts learners and accepted the tutor terms in force. Empty otherwise.
	 */
	Optional<Contactable> contactable(UUID tutorId, String inquirerCountry);

	/**
	 * Whether a tutor may still take part in an inquiry they already have: an ACTIVE account, VERIFIED (not suspended by the
	 * reviewers) and a listing that no moderation case suspended. A lapsed subscription or a paused listing keeps open inquiries.
	 */
	boolean inGoodStanding(UUID tutorId);

	/**
	 * Whether the tutor's listing is live now ({@link TutorListingStatus#isContactable}: verified, listed, subscribed or in the grace). An open
	 * inquiry is read-only while it is not (a lapsed subscription, a listing back in review); a paused listing
	 * ({@code accepting_learners} off) only stops new inquiries.
	 */
	boolean listingLive(UUID tutorId);

	/**
	 * Whether evidence of a moderation case concerns the tutor: a standing case (open, assigned or escalated) about the profile or with
	 * the tutor as its subject, or a takedown that was not restored (an unlifted suspension whose case still exists). The tutor's own
	 * erasure and the retention of their inquiries wait while it holds; a case resolved without action holds nothing.
	 */
	boolean evidenceHeld(UUID tutorId);

	/** Whether a case about the tutor's profile is standing (open, assigned or escalated): every inquiry of the tutor is evidence then. */
	boolean profileCaseStanding(UUID tutorId);

	/**
	 * Whether the tutor directory is switched on for the tutor's country now ({@code tutor_directory.enabled}). While it is off nothing
	 * about the tutor is reachable: existing inquiries included.
	 */
	boolean directoryOpenFor(UUID tutorId);

	/** The subset of these countries where the tutor directory is switched on now. */
	java.util.Set<String> directoryOpenIn(java.util.Collection<String> countryCodes);

	/** Whether the account has a tutor profile (a tutor never starts an inquiry, R14.2). */
	boolean isTutor(UUID userId);

	/** The public name of the tutor as the directory shows it (to the adult who contacted them), or null. */
	String displayName(UUID tutorId);

	/**
	 * A moderation case confirmed something against the tutor (a hidden or removed message of theirs, a suspension): the listing is
	 * SUSPENDED at once and {@link TutorListingChanged} SUSPENDED is published (the open inquiries close). Idempotent.
	 */
	void suspendForCase(UUID tutorId, UUID caseId);

	/** The case that suspended the listing was restored: the listing returns to what it was (open inquiries stay closed). */
	void liftCaseSuspension(UUID tutorId, UUID caseId);

}
