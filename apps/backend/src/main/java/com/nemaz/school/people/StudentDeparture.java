package com.nemaz.school.people;

import java.util.UUID;

/**
 * A module that must end something of a student in the <b>same transaction</b> as their enrollment (M35, D39): the attendance
 * credential and the ID cards. {@code people} calls every bean of this type when a student is withdrawn or marked transferred, so
 * that a lost enrolment never leaves a live card behind. Implementations are idempotent (they revoke what is live and nothing
 * else), write no personal data into logs or audit rows, and must not call back into {@code people}.
 */
public interface StudentDeparture {

	void studentLeft(Departure departure);

	/** Why the student left; the codes map to the revocation reasons of the cards and credentials. */
	enum Reason {

		WITHDRAWN, TRANSFERRED

	}

	record Departure(UUID schoolId, UUID studentId, UUID actorId, Reason reason) {
	}

}
