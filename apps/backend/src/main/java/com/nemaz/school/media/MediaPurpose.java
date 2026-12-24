package com.nemaz.school.media;

/**
 * What a piece of media is for (Database_Design §4.9). Object keys derive from it. A purpose
 * is usable once its owning module registers a {@link MediaPurposePolicy}; until then creating
 * media for it is refused with {@code media.purpose_not_supported}.
 */
public enum MediaPurpose {

	AVATAR, POST, STORY, MESSAGE, PORTFOLIO, SUBMISSION, ASSIGNMENT, LIBRARY, COURSE, RECORDING, TRANSCRIPT,
	VERIFICATION_DOC, IMPORT_FILE, REPORT, BRANDING,
	/** Attachments of safeguarding incident notes (M13): readable only by safeguarding leads. */
	SAFEGUARDING,
	/** The photo on a student's or staff member's ID card (M35): a school record, read through the card only, never in a feed. */
	ID_PHOTO,
	/** The image of a tutor's group class (M47): reviewed with the listing, read through the class only (the tutoring module's policy). */
	GROUP_CLASS,
	/**
	 * A report the platform generated in the background (U-34, {@code reports.report_jobs}): a CSV written by the server from its own
	 * data, never uploaded, readable only by the person who asked for it and only while they still hold the report's permission.
	 */
	REPORT_EXPORT,
	/**
	 * The school's own art for printable badge certificates (D75): a background, an emblem or a scanned signature, uploaded by the badge
	 * managers (SCHOOL context, images only). It is printed, so it is also served as a LARGE rendition (2400 px, the only purpose that
	 * has one); read through the registered {@code certificate_art} row only (the engagement module's policy).
	 */
	CERTIFICATE_ART;

	/** The path segment in object keys: {@code VERIFICATION_DOC} becomes {@code verification-doc}. */
	public String keySegment() {
		return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
	}

}
