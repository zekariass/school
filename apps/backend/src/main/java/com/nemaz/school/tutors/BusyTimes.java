package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The port through which a module that knows when a tutor is already committed (the booking milestone's holds, confirmed lessons and
 * group sessions) tells the bookable-slot computation which times to take away. The tutors module asks every bean of this type and
 * unions the answers; with no bean (the situation until bookings exist) nothing is busy.
 * <p>
 * An implementation returns the <b>lesson</b> intervals only (start and end as booked): the tutor's buffer is applied by the caller.
 * It returns ids of nothing and names nobody: instants only.
 */
public interface BusyTimes {

	/** An interval during which the tutor is busy: {@code startsAt} inclusive, {@code endsAt} exclusive. */
	record Busy(Instant startsAt, Instant endsAt) {

		public Busy {
			if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
				throw new IllegalArgumentException("a busy interval ends after it starts");
			}
		}

	}

	/** The tutor's busy intervals that overlap {@code [from, to)}, in any order. */
	List<Busy> busy(UUID tutorId, Instant from, Instant to);

}
