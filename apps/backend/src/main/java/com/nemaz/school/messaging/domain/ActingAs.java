package com.nemaz.school.messaging.domain;

/** The capacity in which a person takes part in a conversation (shown as a label, and decisive for the live checks). */
public enum ActingAs {

	TEACHER, GUARDIAN, STUDENT, STAFF,

	/** The tutor of a tutor inquiry (R14): never starts one. Only in TUTOR_INQUIRY conversations. */
	TUTOR,

	/** The verified adult who contacted a tutor, for a child or for themself (R14). Only in TUTOR_INQUIRY conversations. */
	INQUIRER

}
