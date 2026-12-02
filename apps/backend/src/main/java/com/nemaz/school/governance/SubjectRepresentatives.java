package com.nemaz.school.governance;

import java.util.UUID;

/**
 * May an adult file a data-subject request for another person (M21a: a guardian for their child)? Implemented by the
 * {@code guardians} module with the rules of {@code GuardianAccess}: an ACTIVE link that is not custody-restricted and allows
 * consent decisions. Asked when a request is filed and again at every export download. Deny by default: when no bean says yes,
 * nobody acts for anybody else.
 */
public interface SubjectRepresentatives {

	boolean mayActFor(UUID requesterUserId, UUID subjectUserId);

}
