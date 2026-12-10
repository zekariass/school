package com.nemaz.school.moderation;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * t6 governance (M21a, U-27): the evidence hold of reported content ({@code moderation_case_id} on the owner's row) lasts as long
 * as its case. A case is removed by the moderation retention purge when its retention ends; the owners' retention jobs then
 * release the hold (and finish a delete the hold postponed). The owners ask here which of their cases still exist.
 */
public interface EvidenceCases {

	/** The ids among {@code caseIds} whose case still exists (its evidence hold stays). */
	Set<UUID> stillHeld(Collection<UUID> caseIds);

	/** Whether a case about this target is still standing (open, assigned or escalated to safeguarding): its evidence must stay. */
	boolean standingCaseAbout(String targetType, UUID targetId);

	/** The ids among {@code caseIds} whose case is still standing (open, assigned or escalated to safeguarding). */
	Set<UUID> standing(Collection<UUID> caseIds);

	/** Whether a standing case has this person as its subject (their content or their conduct). */
	boolean standingCaseWithSubject(UUID userId);

}
