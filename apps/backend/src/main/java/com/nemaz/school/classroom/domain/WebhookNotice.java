package com.nemaz.school.classroom.domain;

import java.time.Instant;

/**
 * A provider notice after its signature was verified, normalized to what the classroom uses (ids and instants; never names, never
 * the body). Fields not carried by a type are null.
 *
 * @param eventId the provider's event id (RealtimeKit: the {@code rtk-uuid} header)
 * @param seatRef our seat reference (the provider's {@code customParticipantId})
 */
public record WebhookNotice(String eventId, Type type, String meetingId, String sessionId, String seatRef, String peerId,
		Instant joinedAt, Instant leftAt, Instant startedAt, Instant endedAt) {

	/** The notices the classroom acts on; anything else is recorded as OTHER and ignored. */
	public enum Type {

		MEETING_STARTED, MEETING_ENDED, PARTICIPANT_JOINED, PARTICIPANT_LEFT, OTHER

	}

}
