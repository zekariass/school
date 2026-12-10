package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.UUID;

/**
 * A tutor's presence in the directory may have changed. Published inside the transaction that changed it (so a listener sees it only
 * after commit, delivered at least once: handle it idempotently and re-read {@link TutorListingStatus} rather than trusting the flag
 * for anything that matters). Ids and codes only: no text of a tutor.
 * <p>
 * The inquiry module closes the open inquiries of a tutor who stops being contactable for good ({@link Reason#SUBSCRIPTION_EXPIRED},
 * {@link Reason#SUSPENDED}, {@link Reason#SUBSCRIPTION_REVERSED}, {@link Reason#ERASED}); {@link Reason#GRACE_STARTED} is only a warning
 * (the listing still shows), and {@link Reason#LISTING_CHANGED_FOR_REVIEW} hides the listing until a reviewer approves the new text.
 *
 * @param tutorId the tutor (their user id)
 * @param reason what happened
 * @param contactable the answer of {@link TutorListingStatus#isContactable} right after the change
 * @param at when
 */
public record TutorListingChanged(UUID tutorId, Reason reason, boolean contactable, Instant at) {

	/** What happened to the listing. */
	public enum Reason {

		/** A trial or a first paid period began. */
		SUBSCRIPTION_STARTED,
		/** A payment extended the subscription (a renewal, or paying again after the listing lapsed). */
		SUBSCRIPTION_RENEWED,
		/** The paid period ended without a payment; the listing still shows for the grace days. */
		GRACE_STARTED,
		/** The trial or the grace ended: the listing is hidden, the data is kept. */
		SUBSCRIPTION_EXPIRED,
		/** The platform took back a paid period (money returned outside the system). */
		SUBSCRIPTION_REVERSED,
		/** A reviewer approved the listing text and photo. */
		LISTING_APPROVED,
		/** A reviewer rejected the listing text and photo. */
		LISTING_REJECTED,
		/** The tutor changed the text or photo of an approved listing: hidden until it is approved again. */
		LISTING_CHANGED_FOR_REVIEW,
		/** A reviewer suspended the tutor (a moderation decision): hidden at once. */
		SUSPENDED,
		/** A suspension ended. */
		REINSTATED,
		/** The verification status changed (verified, back in review or rejected). */
		VERIFICATION_CHANGED,
		/** The tutor erased their profile. */
		ERASED

	}

}
