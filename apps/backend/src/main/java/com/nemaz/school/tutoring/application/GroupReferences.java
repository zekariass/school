package com.nemaz.school.tutoring.application;

import java.util.UUID;

/**
 * The short readable codes of group classes (M47b), derived from ids exactly like the lessons' ({@link LessonReferences}: stable, no
 * column, never a secret or an authority, not guaranteed unique): {@code GRP-XXXX-XXXX} for an enrolment, {@code GRC-XXXX-XXXX} for the
 * receipt of its payment and {@code GSS-XXXX-XXXX} for one session of a weekly time (what the moderators' case read quotes).
 */
public final class GroupReferences {

	private GroupReferences() {
	}

	/** {@code GRP-XXXX-XXXX} of an enrolment id (null for no id). */
	public static String enrolment(UUID enrolmentId) {
		return LessonReferences.code("GRP", enrolmentId);
	}

	/** {@code GRC-XXXX-XXXX} of the payment that paid an enrolment (null for no payment). */
	public static String receipt(UUID paymentId) {
		return LessonReferences.code("GRC", paymentId);
	}

	/** {@code GSS-XXXX-XXXX} of a group session id (null for no id). */
	public static String session(UUID sessionId) {
		return LessonReferences.code("GSS", sessionId);
	}

}
