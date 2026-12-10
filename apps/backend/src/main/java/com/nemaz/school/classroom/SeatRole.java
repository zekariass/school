package com.nemaz.school.classroom;

/** What a person is in a classroom; the provider preset follows from it (and from the room's media format). */
public enum SeatRole {

	/** The tutor who teaches the lesson. */
	HOST,

	/** The learner's seat: the booking adult's account and device, named with the learner's first name (D57). */
	LEARNER,

	/** An adult who watches (view only). */
	OBSERVER

}
