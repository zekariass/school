package com.nemaz.school.tutors;

import java.util.UUID;

/**
 * A tutor can no longer be contacted for safety reasons: a moderation case suspended the listing ({@code caseId}), or a platform
 * reviewer suspended the tutor ({@code caseId} null). Published in that transaction; every open inquiry of the tutor closes
 * (Messaging_Rules R14.7). Ids only. Delivered at least once: listeners are idempotent.
 */
public record TutorListingSuspended(UUID tutorId, UUID caseId) {
}
