package com.nemaz.school.assignments;

import java.util.UUID;

/** An extended deadline is within a day and the student (or the group) has handed nothing in: they and their guardians are reminded once. Ids only. */
public record AssignmentExtensionDueSoon(UUID extensionId, UUID assignmentId, UUID schoolId) {
}
