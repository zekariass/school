package com.nemaz.school.assignments;

import java.util.UUID;

/** An assignment became visible to its students (published now, or by the scheduled job). Ids only, never the title or the instructions. */
public record AssignmentPublished(UUID assignmentId, UUID schoolId) {
}
