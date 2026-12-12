package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutors.BusyTimes;
import com.nemaz.school.tutors.ServiceBookings;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What other parts of the marketplace ask about bookings (M46):
 * <ul>
 * <li>{@link BusyTimes} for the bookable slots: the tutor's ACTIVE time blocks, which are already widened by the buffer of the
 * service each belongs to (the port's contract); a hold that ran out counts as free at once, before the job releases it.</li>
 * <li>{@link ServiceBookings}: a service any booking points at cannot be deleted (it is paused instead).</li>
 * <li>{@link LearnerBookings}: a learner in a lesson that has not happened (held, paid or running) cannot be deleted.</li>
 * </ul>
 */
@Component
class BookingReferences implements BusyTimes, ServiceBookings, LearnerBookings {

	private final JdbcClient jdbc;

	private final Clock clock;

	BookingReferences(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public List<Busy> busy(UUID tutorId, Instant from, Instant to) {
		if (tutorId == null || from == null || to == null || !to.isAfter(from)) {
			return List.of();
		}
		return this.jdbc.sql("""
				select lower(period) as starts_at, upper(period) as ends_at from tutor_time_blocks
				 where tutor_id = :t and active and (expires_at is null or expires_at > :now) and period && tstzrange(:from, :to, '[)')""")
			.param("t", tutorId)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("from", Timestamp.from(from))
			.param("to", Timestamp.from(to))
			.query((rs, i) -> new Busy(Rows.instant(rs, "starts_at"), Rows.instant(rs, "ends_at")))
			.list();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean referenced(UUID serviceId) {
		return this.jdbc.sql("select exists (select 1 from tutoring_bookings where service_id = :s)").param("s", serviceId).query(Boolean.class).single();
	}

	@Override
	@Transactional(readOnly = true)
	public boolean hasFutureBookings(UUID learnerId) {
		return this.jdbc.sql("""
				select exists (select 1 from tutoring_bookings
				                where learner_id = :l and (status in ('CONFIRMED', 'IN_PROGRESS') or (status = 'HELD' and hold_expires_at > :now)))
				    or exists (select 1 from tutoring_group_enrolments e
				                where e.learner_id = :l and (e.status = 'CONFIRMED' or (e.status = 'HELD' and e.hold_expires_at > :now)))
				    or exists (select 1 from tutoring_group_places p where p.learner_id = :l and p.status in ('REQUESTED', 'ACCEPTED'))""")
			.param("l", learnerId)
			.param("now", Timestamp.from(this.clock.instant()))
			.query(Boolean.class)
			.single();
	}

}
