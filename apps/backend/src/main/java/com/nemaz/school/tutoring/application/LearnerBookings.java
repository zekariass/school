package com.nemaz.school.tutoring.application;

import java.util.UUID;

/**
 * Whether a learner is still part of a lesson that has not happened (a held, confirmed or in-progress booking; a group enrolment from
 * M47): such a learner cannot be deleted. Answered from the bookings ({@code BookingReferences}, M46).
 */
public interface LearnerBookings {

	/** Whether the learner has a booking or enrolment that is not over. */
	boolean hasFutureBookings(UUID learnerId);

}
