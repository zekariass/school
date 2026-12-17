package com.nemaz.school.consent;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Policy texts of the platform that are not a consent about a child (M27a): the tutor terms a tutor accepts before being listed,
 * and the family notice an adult is shown before contacting a tutor (and both sides see at the top of a tutor conversation).
 * They are {@code policy_documents} of the country (never a school's, never another country's), versioned like every policy, and
 * an acceptance is an append-only {@code consent_records} row of the person for themself. The texts are DRAFT placeholders until
 * counsel has reviewed them (R__60).
 */
public interface PlatformNotices {

	enum Notice {

		/** Accepted by a tutor before the listing can be submitted, and again after a version that requires it. */
		TUTOR_TERMS,

		/** Shown to an adult before the first message to a tutor, and at the top of every tutor conversation. */
		TUTOR_FAMILY_NOTICE,

		/**
		 * M46: accepted by the booking adult before an online lesson is held (the lesson's audio and video pass through a third-party
		 * provider; docs/Tutor_Marketplace.md 7.2 rule 8), and again after a version that requires it.
		 */
		TUTORING_FAMILY_NOTICE

	}

	/** One published version of a notice in the reader's language (fallback English, then any). */
	record NoticeText(UUID versionId, String versionLabel, String languageCode, String title, String content,
			Instant effectiveFrom) {

		@Override
		public String toString() {
			return "NoticeText[" + this.versionLabel + ", " + this.languageCode + "]";
		}

	}

	/** The current version of the notice of the country, or empty when the country has none (then nothing may rely on it). */
	Optional<NoticeText> current(Notice notice, String countryCode, String languageCode);

	/**
	 * Whether {@code versionId} is a published version (any language) of the country's current label of the notice. A notice the
	 * person was shown is accepted only when it is still the current one.
	 */
	boolean isCurrent(Notice notice, String countryCode, UUID versionId);

	/**
	 * Records that the person accepted (or was shown and acknowledged) {@code versionId} for themself, in the caller's transaction.
	 * Idempotent per person and version. 409 {@code consent.version_outdated} when it is not the current version of the country.
	 */
	void accept(UUID userId, Notice notice, String countryCode, UUID versionId);

	/**
	 * Whether the person accepted a version of the country's notice that is still in force: the newest version that requires a new
	 * acceptance ({@code requires_reconsent}) is not newer than the one accepted.
	 */
	boolean acceptedInForce(UUID userId, Notice notice, String countryCode);

}
