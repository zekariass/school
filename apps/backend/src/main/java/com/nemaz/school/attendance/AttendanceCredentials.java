package com.nemaz.school.attendance;

import java.time.Instant;
import java.util.UUID;

/**
 * What the ID card module (M35) may ask of the attendance credentials (M7e): the QR printed on a card <b>is</b> the person's
 * attendance credential (a random 128-bit token, never the student number or a login code, only its keyed hash stored). The caller
 * has already authorized the issue (it checked {@code school.idcards.manage}); nothing here checks a permission.
 * <p>
 * The token is returned once and must never be logged, audited, put in an event or an error ({@link IssuedCardCredential} redacts
 * its {@code toString}). One live credential per person: issuing for a card revokes the person's live credential first
 * (REPLACED), in the caller's transaction.
 */
public interface AttendanceCredentials {

	/**
	 * Issues the credential of a card for a student ({@code studentId}) or a staff member ({@code staffId}, a {@code school_staff}
	 * id): exactly one of the two. It is valid until {@code expiresAt}; any live credential of the person is revoked as REPLACED.
	 * Throws 409/500-class {@code ApiException}s of the credential service (no pepper key configured, person not active).
	 */
	IssuedCardCredential issueForCard(UUID schoolId, UUID idCardId, UUID studentId, UUID staffId, Instant expiresAt, UUID actorId);

	/** Revokes the credential (idempotent: a revoked one is left as it is) with a reason; the next scan of its card is refused and logged. */
	void revoke(UUID schoolId, UUID credentialId, Reason reason, UUID actorId);

	enum Reason {

		LOST, REPLACED, LEFT_SCHOOL, SUSPECTED_COPY, OTHER

	}

	record IssuedCardCredential(UUID credentialId, String token) {

		@Override
		public String toString() {
			return "IssuedCardCredential[redacted]";
		}

	}

}
