package com.nemaz.school.governance;

import java.util.UUID;

/**
 * Another module's own legal holds on a person (docs/Safeguarding_Rules.md S6.3: a held moderation case or safeguarding
 * incident the person is a party of). A data-subject request about such a person waits HELD for a human, exactly as for a
 * governance hold, and the requester is never told why. Implemented by the {@code moderation} module.
 */
public interface LegalHoldSource {

	boolean holdsUser(UUID userId);

}
