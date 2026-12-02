package com.nemaz.school.people;

import java.util.UUID;

/**
 * A student's enrollment ended because they finished the school's final grade (status GRADUATED, set by the year-end
 * rollover); class memberships and login codes ended with it. Published in the changing transaction, delivered at least once.
 */
public record StudentGraduated(UUID schoolId, UUID studentId, UUID enrollmentId, UUID actorId) {
}
