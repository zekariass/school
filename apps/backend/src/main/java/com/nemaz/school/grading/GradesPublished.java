package com.nemaz.school.grading;

import java.time.Instant;
import java.util.UUID;

/**
 * Results were released to families: the results of one assessment ({@code ASSESSMENT}) or the period grades of a subject and
 * period of a class ({@code PERIOD}). Published in the transaction that released them; ids and the time only, never a mark, a
 * title, a subject name or a child. {@code assessmentId} is set for ASSESSMENT, {@code subjectId} and {@code academicPeriodId}
 * for PERIOD; {@code batchId} is new for every publication and identifies it for idempotent listeners.
 */
public record GradesPublished(UUID batchId, UUID schoolId, UUID classId, Kind kind, UUID assessmentId, UUID subjectId,
		UUID academicPeriodId, Instant publishedAt) {

	public enum Kind {

		ASSESSMENT, PERIOD

	}

}
