package com.nemaz.school.classroom;

import java.time.Instant;
import java.util.UUID;

/**
 * What an owner module asks for when one of its people joins (after it authorized the call itself).
 *
 * @param role the seat's role
 * @param subjectUserId the user the seat belongs to: the tutor (HOST) or the adult who booked or watches (LEARNER, OBSERVER); never
 * a child (a child has no marketplace account, D57)
 * @param displayName the name the provider shows: the tutor's display name or the learner's first name only (1 to 40 characters,
 * no control characters). Never logged, audited or put in an event; {@link #toString} redacts it
 * @param mediaFormat the lesson's format (it must match the room once the room exists)
 * @param windowStart when the lesson starts (joining opens {@code classroom.join_opens_minutes} before)
 * @param windowEnd when the lesson ends (joining closes then; the token expires 15 minutes later)
 * @param hostUserId the user of the HOST seat of this owner (the tutor), or null when the owner names none: the classroom then makes sure
 * the host's seat exists (with its random reference) so that a learner's join can answer {@link JoinTicket#hostRef()} before the tutor
 * has joined; a seat that never joined has no presence and no cost. Never answered to anybody
 */
public record JoinRequest(SeatRole role, UUID subjectUserId, String displayName, MediaFormat mediaFormat, Instant windowStart,
		Instant windowEnd, UUID hostUserId) {

	public JoinRequest(SeatRole role, UUID subjectUserId, String displayName, MediaFormat mediaFormat, Instant windowStart, Instant windowEnd) {
		this(role, subjectUserId, displayName, mediaFormat, windowStart, windowEnd, null);
	}

	@Override
	public String toString() {
		return "JoinRequest[role=" + this.role + ", subjectUserId=" + this.subjectUserId + ", displayName=redacted, mediaFormat="
				+ this.mediaFormat + ", windowStart=" + this.windowStart + ", windowEnd=" + this.windowEnd + "]";
	}

}
