package com.nemaz.school.classroom;

import java.time.Instant;

/**
 * What a join returns: the provider's participant token (a credential), when it expires, an opaque reference of the room and the
 * provider code (which client kit to open). The owner's HTTP layer returns it once with {@code Cache-Control: no-store} and never
 * through an idempotency store; nobody stores, logs, audits or publishes the token. {@link #toString} redacts it.
 *
 * @param hostRef the host seat's opaque random reference (the {@code custom_participant_id} the provider shows for the host), or null when the
 * owner named no host: a client of a host-centred room keeps only the participant with this reference. Never a user id, and not a credential
 */
public record JoinTicket(String token, Instant expiresAt, String roomRef, String provider, String hostRef) {

	public JoinTicket(String token, Instant expiresAt, String roomRef, String provider) {
		this(token, expiresAt, roomRef, provider, null);
	}

	@Override
	public String toString() {
		return "JoinTicket[token=redacted, expiresAt=" + this.expiresAt + ", roomRef=" + this.roomRef + ", provider=" + this.provider + "]";
	}

}
