package com.nemaz.school.governance;

import java.util.UUID;

/**
 * The person a data-subject request is about ({@code users.id}). For a guardian's request about their child, this is the child,
 * never the guardian.
 */
public record DataSubject(UUID userId) {

	public DataSubject {
		if (userId == null) {
			throw new IllegalArgumentException("userId");
		}
	}

}
