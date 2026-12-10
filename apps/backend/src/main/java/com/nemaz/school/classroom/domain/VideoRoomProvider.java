package com.nemaz.school.classroom.domain;

import java.time.Instant;
import java.util.Optional;

/**
 * The port of a video provider (adapters: {@code REALTIMEKIT} deployed, {@code SIMULATED} in local and test only). An adapter sends
 * only what the provider requires, maps its answers field by field, never retries a write whose outcome is unknown, and fails with a
 * {@link VideoProviderException} that carries a code (never the provider's text or a body). Records that hold a token or a name
 * redact {@code toString}.
 */
public interface VideoRoomProvider {

	/** The provider code, stored on the room ({@code REALTIMEKIT}, {@code SIMULATED}). */
	String code();

	/** True for the simulated provider: refused outside the local and test profiles by the registry. */
	default boolean simulated() {
		return false;
	}

	/** Creates a meeting. Never asks the provider to record. */
	CreatedRoom createRoom(RoomSpec spec);

	/** Adds a participant to a meeting with an explicit token life and returns the provider's participant id and token. */
	IssuedParticipant addParticipant(String meetingId, ParticipantSpec spec);

	/** Revokes one token (used when an issued token could not be recorded on our side). */
	void revokeToken(String meetingId, String participantId, String token);

	/** Ends the live session of a meeting (everybody is removed). */
	void endSession(String meetingId);

	/** Disables a meeting: no token of it can join again. */
	void disable(String meetingId);

	/** The provider's record of one participant in one session; empty when the provider has none (a no-show). */
	Optional<ParticipantReport> sessionParticipant(String sessionId, String participantId);

	/**
	 * A meeting to create (the meeting type, video or audio, follows from the participants' presets).
	 *
	 * @param title an opaque title (the room reference): never a name, subject or lesson text
	 */
	record RoomSpec(String title) {
	}

	record CreatedRoom(String meetingId) {
	}

	/**
	 * A participant to add: our random seat reference (the provider's {@code custom_participant_id}), the preset, the name shown
	 * (redacted in {@code toString}) and the token's validity.
	 */
	record ParticipantSpec(String customParticipantId, String presetName, String name, Instant notBefore, Instant expiresOn) {

		@Override
		public String toString() {
			return "ParticipantSpec[customParticipantId=" + this.customParticipantId + ", presetName=" + this.presetName
					+ ", name=redacted, notBefore=" + this.notBefore + ", expiresOn=" + this.expiresOn + "]";
		}

	}

	/** What the provider answered for a new participant; the token is redacted in {@code toString}. */
	record IssuedParticipant(String participantId, String token, Instant expiresOn) {

		@Override
		public String toString() {
			return "IssuedParticipant[participantId=" + this.participantId + ", token=redacted, expiresOn=" + this.expiresOn + "]";
		}

	}

	/**
	 * The provider's report of a participant in a session.
	 *
	 * @param leftAt null while the participant is still there
	 * @param durationMinutes as the provider reports it (informational; seconds are computed from the instants)
	 */
	record ParticipantReport(String customParticipantId, Instant joinedAt, Instant leftAt, Double durationMinutes) {
	}

}
