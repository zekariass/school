package com.nemaz.school.timetable;

import java.util.UUID;

/**
 * A run of the timetable generator was queued (published in the requesting transaction; delivered at least once). The listener takes
 * the job's lease first, so a second delivery does nothing. Carries ids only.
 */
public record TimetableGenerationRequested(UUID jobId, UUID schoolId) {
}
