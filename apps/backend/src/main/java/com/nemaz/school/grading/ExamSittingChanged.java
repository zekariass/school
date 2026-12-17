package com.nemaz.school.grading;

import java.util.UUID;

/**
 * An exam sitting was scheduled, moved or cancelled (M42 follow-up). Published in the transaction that changed it; ids only, never the
 * title, a time, a code or a question. {@code eventId} is new for every change and identifies it for idempotent listeners (a sitting
 * that is moved twice is announced twice). The students of the class are told by the grading module's own listener.
 */
public record ExamSittingChanged(UUID eventId, UUID schoolId, UUID classId, UUID sittingId, UUID quizId, Kind kind) {

	public enum Kind {

		/** A sitting was scheduled for a quiz. */
		SCHEDULED,

		/** The window of a scheduled sitting changed (only possible before it opens). */
		RESCHEDULED,

		/** A sitting nobody had started was cancelled. */
		CANCELLED

	}

}
