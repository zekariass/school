package com.nemaz.school.support;

import java.time.Duration;
import java.util.UUID;

import org.awaitility.Awaitility;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Deleting inbox rows while the asynchronous {@code NotificationFanout} still works on them deadlocks (or fails on the foreign
 * key of {@code notification_deliveries}) and leaves {@code NotificationsCreated} publications incomplete forever. A test that
 * wants a clean inbox deletes through here: it first waits until the fan-out publications of <b>its own</b> notifications are
 * complete (never for all publications of the shared context), then deletes only the rows it asked for.
 */
public final class NotificationFanoutSupport {

	private NotificationFanoutSupport() {
	}

	/** Waits until no incomplete {@code NotificationsCreated} publication names a notification of the school (and type). */
	public static void awaitFanout(JdbcTemplate jdbc, UUID schoolId, String typeCodeLike) {
		Awaitility.await("fan-out of the notifications of school " + schoolId)
			.atMost(Duration.ofSeconds(30))
			.pollInterval(Duration.ofMillis(50))
			.until(() -> jdbc.queryForObject("""
					select count(*) from event_publication ep
					where ep.completion_date is null and ep.event_type like '%NotificationsCreated'
					  and exists (select 1 from notifications n
					              where n.school_id = ? and n.type_code like ?
					                and position(n.id::text in ep.serialized_event::text) > 0)""", Integer.class, schoolId,
					typeCodeLike) == 0);
	}

	/** Waits until the fan-out (real-time event and push) of this one notification is complete. */
	public static void awaitFanoutOf(JdbcTemplate jdbc, UUID notificationId) {
		Awaitility.await("fan-out of notification " + notificationId)
			.atMost(Duration.ofSeconds(30))
			.pollInterval(Duration.ofMillis(50))
			.until(() -> jdbc.queryForObject("""
					select count(*) from event_publication
					where completion_date is null and event_type like '%NotificationsCreated'
					  and position(?::text in serialized_event::text) > 0""", Integer.class, notificationId.toString()) == 0);
	}

	/** Deletes every notification of the school once its own fan-out is through. */
	public static int deleteNotifications(JdbcTemplate jdbc, UUID schoolId) {
		return deleteNotifications(jdbc, schoolId, "%");
	}

	/** Deletes the school's notifications whose type matches {@code typeCodeLike}, once their own fan-out is through. */
	public static int deleteNotifications(JdbcTemplate jdbc, UUID schoolId, String typeCodeLike) {
		awaitFanout(jdbc, schoolId, typeCodeLike);
		return jdbc.update("delete from notifications where school_id = ? and type_code like ?", schoolId, typeCodeLike);
	}

}
