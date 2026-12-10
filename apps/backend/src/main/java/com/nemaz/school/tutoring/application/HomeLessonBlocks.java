package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tutor's time taken by the lessons agreed in a home request (M48), in the table the online bookings use (M46, {@code tutor_time_blocks}): one
 * block per agreed lesson, source {@code HOME_LESSON}, {@code source_id} the id of the lesson's AGREED row, widened by the buffer of the service. The
 * GiST exclusion constraint of M46 decides whether two commitments of a tutor overlap, so an insert here fails with SQLSTATE 23P01
 * ({@link BookingStore#exclusionViolated}) when the time is taken. A block is removed when the request ends (decline, cancel, complete, retention) and, by
 * a trigger of the migration, whenever its AGREED row is deleted (a cascade from the request, the learner, the tutor's profile or an erasure).
 */
@Component
class HomeLessonBlocks {

	static final String SOURCE = "HOME_LESSON";

	private final JdbcClient jdbc;

	HomeLessonBlocks(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** The lesson's block; throws the database's exclusion violation when it overlaps an active block of the tutor. */
	void insert(UUID tutorId, UUID lessonId, Instant startsAt, int durationMinutes, int bufferMinutes) {
		Duration buffer = Duration.ofMinutes(bufferMinutes);
		Instant from = startsAt.minus(buffer);
		Instant to = startsAt.plus(Duration.ofMinutes(durationMinutes)).plus(buffer);
		this.jdbc.sql("""
				insert into tutor_time_blocks (tutor_id, period, source_type, source_id) values (:t, tstzrange(:from, :to, '[)'), :type, :id)""")
			.param("t", tutorId)
			.param("from", Timestamp.from(from))
			.param("to", Timestamp.from(to))
			.param("type", SOURCE)
			.param("id", lessonId)
			.update();
	}

	/** Every block of the request's agreed lessons goes (an ended request commits the tutor to nothing). */
	void releaseAll(UUID requestId) {
		this.jdbc.sql("""
				delete from tutor_time_blocks
				 where source_type = :type and source_id in (select id from tutoring_home_request_times where request_id = :r and kind = 'AGREED')""")
			.param("type", SOURCE)
			.param("r", requestId)
			.update();
	}

}
