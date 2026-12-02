package com.nemaz.school.people;

import java.util.UUID;

/** A TRANSFERRED student was reinstated (back to ACTIVE; class memberships and cards are added again by hand). Ids only. */
public record StudentReinstated(UUID schoolId, UUID studentId, UUID enrollmentId, UUID actorId) {
}
