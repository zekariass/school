package com.nemaz.school.assignments;

import java.util.UUID;

/**
 * The deadline of one student or one group was set, changed or taken back: the student (or the members of the group) and their
 * guardians are told once. {@code changeId} is the id of the history row. Ids only: no date, reason or name.
 */
public record AssignmentDeadlineChanged(UUID changeId, UUID assignmentId, UUID schoolId) {
}
