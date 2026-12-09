package com.nemaz.school.moderation;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * For an owning module whose content is read only through a case (Messaging_Rules R14.9: a tutor conversation has no school and
 * no general review): the OPEN case {@code caseId} as the caller may work it (their queue, no conflict: not about themselves,
 * their child or their own report), or empty. The owner checks that the case's target belongs to what is being read, reads with
 * a mandatory reason, and audits every read. A resolved case does not open anything.
 */
public interface CaseBoundReads {

	record OpenCase(UUID caseId, String targetType, UUID targetId, UUID schoolId, String queue) {
	}

	Optional<OpenCase> workableOpenCase(CurrentUser user, UUID caseId);

}
