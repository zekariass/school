package com.nemaz.school.tutors;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The port through which a module that knows when a tutor is already committed (the booking milestone's holds, confirmed lessons and
 * group sessions) tells the bookable-slot computation which times to take away. The tutors module asks every bean of this type and
 * unions the answers; with no bean (the situation until bookings exist) nothing is busy.
 * <p>
 * <b>The contract (it is the exclusion constraint of the bookings, D57):</b> an implementation returns every commitment of the tutor,
 * <em>tutor-wide</em> (all services, individual lessons and group sessions), with each interval <b>already widened by the buffer of the
 * service it belongs to</b> (start minus that buffer, end plus that buffer). The slot computation then widens each candidate by the
 * candidate service's own buffer and refuses any overlap, so two commitments never come closer than the larger of what each asked for
 * on its own side, exactly like the database's {@code tstzrange(starts_at - buffer, ends_at + buffer)} test. It returns ids of nothing
 * and names nobody: instants only.
 */
public interface BusyTimes {

	/** An interval during which the tutor is busy, already widened by its own buffer: {@code startsAt} inclusive, {@code endsAt} exclusive. */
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
