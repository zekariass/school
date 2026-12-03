package com.nemaz.school.grading;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Results were released to families: the results of one assessment ({@code ASSESSMENT}) or the period grades of a subject and
 * period of a class ({@code PERIOD}). Published in the transaction that released them; ids and the time only, never a mark, a
 * title, a subject name or a child. {@code assessmentId} is set for ASSESSMENT, {@code subjectId} and {@code academicPeriodId}
 * for PERIOD; {@code batchId} is new for every publication and identifies it for idempotent listeners. {@code objectiveIds} are the
 * learning objectives the assessment was tagged with when it was published (empty when it has none, for PERIOD and while the
 * curriculum feature is off): the evidence feed reads the results itself and never takes a mark from the event.
 */
public record GradesPublished(UUID batchId, UUID schoolId, UUID classId, Kind kind, UUID assessmentId, UUID subjectId,
		UUID academicPeriodId, List<UUID> objectiveIds, Instant publishedAt) {

	public GradesPublished {
		objectiveIds = List.copyOf(objectiveIds);
	}

	public enum Kind {

		ASSESSMENT, PERIOD,

		/** An assessment of a plan published together with its marklist (M40): it feeds the evidence, the families are told by the marklist's PERIOD event. */
		MARKLIST_ASSESSMENT

	}

}
