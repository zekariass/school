package com.nemaz.school.assignments;

import java.util.UUID;

/** A published assignment is due within a day: the students who have not handed anything in, and their guardians, are reminded once. Ids only. */
public record AssignmentDueSoon(UUID assignmentId, UUID schoolId) {
}
