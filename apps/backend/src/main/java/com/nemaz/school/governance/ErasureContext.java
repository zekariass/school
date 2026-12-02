package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

/**
 * What a hook needs to erase: the request, the person, who filed it (the person or their guardian: the actor of any history row
 * a hook must append), and the schools under a legal hold at this moment (read under the shared hold lock that governance holds
 * for the hook's transaction). Rows of a held school stay untouched.
 */
public record ErasureContext(UUID requestId, UUID subjectUserId, UUID requestedBy, Set<UUID> heldSchools) {

	public ErasureContext {
		heldSchools = Set.copyOf(heldSchools);
	}

	public boolean schoolHeld(UUID schoolId) {
		return schoolId != null && this.heldSchools.contains(schoolId);
	}

}
