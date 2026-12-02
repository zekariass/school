package com.nemaz.school.attendance.application;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.attendance.AttendanceCredentials;
import com.nemaz.school.attendance.application.CheckinModels.CredentialReason;
import com.nemaz.school.attendance.application.CheckinModels.IssuedAttendanceCredential;
import com.nemaz.school.people.StudentDeparture;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The attendance credentials for the ID card module (M35) and for the departure of a student (D39): a card's QR is the person's
 * attendance credential, a transferred or withdrawn student's live credential is revoked (LEFT_SCHOOL) in the same transaction as
 * the status change, so a kept card is refused (and logged) at its next scan. Idempotent: it revokes what is live and nothing else.
 */
@Component
@Transactional
class DefaultAttendanceCredentials implements AttendanceCredentials, StudentDeparture {

	private final CredentialService credentials;

	DefaultAttendanceCredentials(CredentialService credentials) {
		this.credentials = credentials;
	}

	@Override
	public IssuedCardCredential issueForCard(UUID schoolId, UUID idCardId, UUID studentId, UUID staffId, Instant expiresAt, UUID actorId) {
		IssuedAttendanceCredential issued = this.credentials.issueForCard(schoolId, idCardId, studentId, staffId, expiresAt, actorId);
		return new IssuedCardCredential(issued.credential().id(), issued.qrPayload());
	}

	@Override
	public void revoke(UUID schoolId, UUID credentialId, AttendanceCredentials.Reason reason, UUID actorId) {
		this.credentials.revokeById(schoolId, credentialId, CredentialReason.valueOf(reason.name()), actorId);
	}

	@Override
	public void studentLeft(Departure departure) {
		this.credentials.revokeForLeaver(departure.schoolId(), true, departure.studentId(), departure.actorId());
	}

}
