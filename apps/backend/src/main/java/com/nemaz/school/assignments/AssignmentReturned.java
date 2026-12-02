package com.nemaz.school.assignments;

import java.util.UUID;

/** A teacher returned a submission, or asked for a resubmission. Ids only, never the feedback or the work. */
public record AssignmentReturned(UUID submissionId, UUID assignmentId, UUID schoolId) {
}
