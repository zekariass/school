package com.nemaz.school.curriculum;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One piece of evidence that a student touched an objective: a result, a quiz attempt or an approved portfolio item. Evidence is
 * <em>not</em> mastery; only a teacher decides that (M16b).
 *
 * @param studentId the student (a {@code student_profiles} id, which is the user id)
 * @param schoolId the school the work belongs to
 * @param objectiveId the learning objective
 * @param source the kind of the source object
 * @param sourceId the source object's id (an assessment result, a quiz attempt, a portfolio item)
 * @param scoreNormalized 0 to 1, or null when the source has no score (a portfolio item)
 * @param observedAt when the student did the work
 * @param recordedBy the teacher or user behind it, null for a system listener
 */
public record EvidenceRecord(UUID studentId, UUID schoolId, UUID objectiveId, EvidenceSource source, UUID sourceId,
		BigDecimal scoreNormalized, Instant observedAt, UUID recordedBy) {
}
