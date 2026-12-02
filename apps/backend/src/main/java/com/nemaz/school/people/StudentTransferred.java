package com.nemaz.school.people;

import java.time.LocalDate;
import java.util.UUID;

/** A student was marked TRANSFERRED (D39: a status only); class memberships, login codes, credentials and cards ended with it. Ids only. */
public record StudentTransferred(UUID schoolId, UUID studentId, UUID enrollmentId, LocalDate leftOn, UUID actorId) {
}
