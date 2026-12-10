package com.nemaz.school.tutoring.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Whether a learner is still part of a lesson that has not happened (a held, awaiting-payment, confirmed or in-progress booking, a
 * group enrolment): such a learner cannot be deleted. The booking milestone (M46) replaces {@link NoBookingsYet} with the real check;
 * until then no booking exists and nothing blocks a delete.
 */
public interface LearnerBookings {

	/** Whether the learner has a booking or enrolment that is not over. */
	boolean hasFutureBookings(UUID learnerId);

	/** The answer while no booking exists: never. */
	@Component
	class NoBookingsYet implements LearnerBookings {

		@Override
		public boolean hasFutureBookings(UUID learnerId) {
			return false;
		}

	}

}
