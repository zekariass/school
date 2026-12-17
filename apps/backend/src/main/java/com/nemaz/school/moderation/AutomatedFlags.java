package com.nemaz.school.moderation;

import java.util.UUID;

/**
 * A module's automated safety signal to the moderation workflow (docs/Safeguarding_Rules.md, Messaging_Rules R14.7): a pattern
 * no single person reports, such as a tutor's first contact with many parents of children. It never decides anything: it puts
 * the target in front of a person. The case is created (source AUTOMATED, priority HIGH, the queue its tenant decides: a target
 * without a school goes to the PLATFORM queue) or, when an open case of the target exists, raised to HIGH. Ids and codes only:
 * never text, never a name. Runs in the caller's transaction; the caller makes it idempotent (at most once per window).
 */
public interface AutomatedFlags {

	/**
	 * @param reasonCode a code of {@link ReasonCodes}; recorded in the audit row of the flag
	 * @return true when a new case was opened, false when an open case was raised or nothing changed
	 */
	boolean flag(String targetType, UUID targetId, String reasonCode);

}
