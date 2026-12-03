package com.nemaz.school.grading;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A published result was changed by an approved amendment (M40). Ids and the school-local date only, never an old or a new mark, a
 * rank, a reason or a note: the students and guardians are told that a result in a subject changed on a date, nothing more.
 * {@code eventId} is new for every amendment and identifies it for idempotent listeners.
 */
public record ResultAmended(UUID eventId, UUID schoolId, UUID classId, UUID subjectId, UUID studentId, LocalDate amendedOn) {
}
