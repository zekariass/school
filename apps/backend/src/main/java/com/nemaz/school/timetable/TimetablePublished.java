package com.nemaz.school.timetable;

import java.util.UUID;

/** A timetable version was published. Published in that transaction; ids only, never a subject, a class or a name. */
public record TimetablePublished(UUID versionId, UUID schoolId) {
}
