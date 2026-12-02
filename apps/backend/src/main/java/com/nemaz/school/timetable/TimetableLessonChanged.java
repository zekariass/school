package com.nemaz.school.timetable;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A lesson was changed for one date (an override was added) or the change was taken back ({@code removed}). Published in that
 * transaction; ids and the date only: never the reason, a subject or a name. {@code substituteTeacherId} is the substitute of
 * a SUBSTITUTE override, else null.
 */
public record TimetableLessonChanged(UUID overrideId, UUID schoolId, UUID entryId, LocalDate onDate, UUID substituteTeacherId,
		boolean removed) {
}
