package com.nemaz.school.classroom.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The retention job of the classroom ({@code classroom.retention}): the first names on seats are cleared
 * {@code display-name-retention} (30 days) after the room ended (or was created); the normalized webhook events (the replay guard)
 * go after {@code webhook-event-retention} (30 days); rooms with their seats, presence and usage go after {@code room-retention}
 * (400 days), in batches, each batch in its own transaction that opens the append-only escape hatch of {@code classroom_presence}
 * for that transaction only (never a session setting, never on a request path). Idempotent, safe on several instances (ShedLock),
 * logs counts only. Returns {@code Integer}: ShedLock refuses primitive return types.
 */
@Component
public class ClassroomRetention {

	private static final Logger log = LoggerFactory.getLogger(ClassroomRetention.class);

	private static final int BATCH = 200;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final Clock clock;

	private final ClassroomProperties props;

	ClassroomRetention(JdbcClient jdbc, TransactionTemplate tx, Clock clock, ClassroomProperties props) {
		this.jdbc = jdbc;
		this.tx = tx;
		this.clock = clock;
		this.props = props;
	}

	@Scheduled(cron = "0 50 3 * * *", zone = "UTC")
	@SchedulerLock(name = "classroom.retention", lockAtMostFor = "PT30M")
	public Integer purgeJob() {
		return purgeExpired();
	}

	/** One pass; returns how many rooms were deleted. */
	public Integer purgeExpired() {
		Instant now = this.clock.instant();
		int names = this.jdbc.sql("""
				update classroom_seats s set display_name = null
				from classroom_rooms r
				where r.id = s.room_id and s.display_name is not null and coalesce(r.ended_at, r.closed_at, r.created_at) < :before""")
			.param("before", Timestamp.from(now.minus(this.props.displayNameRetention())))
			.update();
		int events = this.jdbc.sql("delete from classroom_webhook_events where received_at < :before")
			.param("before", Timestamp.from(now.minus(this.props.webhookEventRetention())))
			.update();
		Instant roomsBefore = now.minus(this.props.roomRetention());
		int rooms = 0;
		int deleted;
		do {
			Integer n = this.tx.execute((status) -> {
				List<UUID> ids = this.jdbc.sql("select id from classroom_rooms where created_at < :before order by created_at limit :n")
					.param("before", Timestamp.from(roomsBefore))
					.param("n", BATCH)
					.query(UUID.class)
					.list();
				if (ids.isEmpty()) {
					return 0;
				}
				UUID[] batch = ids.toArray(UUID[]::new);
				this.jdbc.sql("select set_config('school.retention_purge', 'on', true)").query().listOfRows();
				this.jdbc.sql("""
						delete from classroom_presence where seat_id in (select id from classroom_seats where room_id = any(:ids))""")
					.param("ids", batch)
					.update();
				this.jdbc.sql("delete from classroom_usage where room_id = any(:ids)").param("ids", batch).update();
				this.jdbc.sql("delete from classroom_seats where room_id = any(:ids)").param("ids", batch).update();
				return this.jdbc.sql("delete from classroom_rooms where id = any(:ids)").param("ids", batch).update();
			});
			deleted = (n != null) ? n : 0;
			rooms += deleted;
		}
		while (deleted == BATCH);
		if (names > 0 || events > 0 || rooms > 0) {
			log.info("Classroom retention: {} name(s) cleared, {} webhook event(s) and {} room(s) removed", names, events, rooms);
		}
		return rooms;
	}

}
