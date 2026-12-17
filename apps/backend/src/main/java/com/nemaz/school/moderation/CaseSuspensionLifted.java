package com.nemaz.school.moderation;

import java.util.UUID;

/**
 * The suspension a case decided was lifted (a school suspension, or the platform account lock: UNLOCK_USER), published in that
 * transaction. Ids and codes only. For the owners of what the suspension also took down (a tutor's listing and ban markers).
 */
public record CaseSuspensionLifted(UUID caseId, UUID schoolId, String targetType, UUID targetId, String level) {
}
