package com.nemaz.school.classroom.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.classroom.ClassroomMeetingEnded;
import com.nemaz.school.classroom.ClassroomParticipantJoined;
import com.nemaz.school.classroom.application.ClassroomStore.Room;
import com.nemaz.school.classroom.application.ClassroomStore.Seat;
import com.nemaz.school.classroom.domain.WebhookNotice;
import com.nemaz.school.classroom.domain.WebhookNotice.Type;
import com.nemaz.school.common.id.Ids;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies a verified, normalized provider notice, provider-neutral. Everything happens in <b>one</b> transaction: the event row
 * (once per provider and event id), the presence row, the room's state, the usage and the owner's event. If any of it fails, none
 * of it is kept and the caller answers 5xx, so the provider retries and the retry is processed (no event row stays behind as a
 * false "done").
 * <p>
 * A notice is ignored (and answered 200) when its meeting or seat is unknown here, when it names a seat of another meeting, when the
 * room's owner type has no policy, or when its instants are not plausible. Presence rows exist only for seats we created.
 */
@Component
public class ClassroomEventIntake {

	/** How far a notice's instants may lie outside the room's life before they are refused as implausible. */
	private static final Duration PLAUSIBLE = Duration.ofDays(1);

	/** What happened to a notice. */
	public enum Outcome {

		PROCESSED, IGNORED, REPLAYED

	}

	private final ClassroomStore store;

	private final ClassroomUsage usage;

	private final ClassroomOwners owners;

	private final ClassroomService classroom;

	private final JdbcClient jdbc;

	private final TransactionTemplate tx;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	ClassroomEventIntake(ClassroomStore store, ClassroomUsage usage, ClassroomOwners owners, ClassroomService classroom, JdbcClient jdbc,
			TransactionTemplate tx, ApplicationEventPublisher events, Clock clock) {
		this.store = store;
		this.usage = usage;
		this.owners = owners;
		this.classroom = classroom;
		this.jdbc = jdbc;
		this.tx = tx;
		this.events = events;
		this.clock = clock;
	}

	public Outcome apply(String providerCode, WebhookNotice notice) {
		Outcome outcome = this.tx.execute((status) -> applyInTransaction(providerCode, notice));
		return (outcome != null) ? outcome : Outcome.IGNORED;
	}

	private Outcome applyInTransaction(String provider, WebhookNotice notice) {
		Instant now = this.clock.instant();
		UUID eventRow = Ids.newId();
		int inserted = this.jdbc.sql("""
				insert into classroom_webhook_events (id, provider, event_id, event_type, status, received_at)
				values (:id, :provider, :event, :type, 'PROCESSED', :now)
				on conflict (provider, event_id) do nothing""")
			.param("id", eventRow)
			.param("provider", provider)
			.param("event", notice.eventId())
			.param("type", notice.type().name())
			.param("now", Timestamp.from(now))
			.update();
		if (inserted == 0) {
			return Outcome.REPLAYED;
		}
		Room room = locate(provider, notice);
		if (room == null) {
			return ignored(eventRow, null, "unknown_meeting");
		}
		if (this.owners.policy(room.ownerType()).isEmpty()) {
			return ignored(eventRow, room.id(), "unknown_owner");
		}
		return switch (notice.type()) {
			case MEETING_STARTED -> {
				this.store.sessionStarted(room.id(), notice.sessionId(), plausible(room, notice.startedAt(), now));
				yield processed(eventRow, room.id());
			}
			case MEETING_ENDED -> ended(eventRow, room, notice, now);
			case PARTICIPANT_JOINED, PARTICIPANT_LEFT -> participant(eventRow, room, notice, now);
			case OTHER -> ignored(eventRow, room.id(), "other_event");
		};
	}

	/** The room by meeting id; a participant notice without one is located through its seat. */
	private Room locate(String provider, WebhookNotice notice) {
		if (notice.meetingId() != null) {
			return this.store.roomByMeeting(provider, notice.meetingId()).orElse(null);
		}
		if (notice.seatRef() == null) {
			return null;
		}
		Seat seat = this.store.seatByRef(notice.seatRef()).orElse(null);
		if (seat == null) {
			return null;
		}
		Room room = this.store.roomById(seat.roomId(), true).orElse(null);
		return (room != null && provider.equals(room.provider())) ? room : null;
	}

	private Outcome ended(UUID eventRow, Room room, WebhookNotice notice, Instant now) {
		Instant endedAt = plausible(room, notice.endedAt(), now);
		this.store.sessionEnded(room.id(), notice.sessionId(), (endedAt != null) ? endedAt : now);
		Room after = this.store.roomById(room.id(), false).orElseThrow();
		this.usage.recompute(after, false);
		this.events.publishEvent(new ClassroomMeetingEnded(room.ownerType(), room.ownerId(), room.id(),
				(after.endedAt() != null) ? after.endedAt() : now));
		return processed(eventRow, room.id());
	}

	private Outcome participant(UUID eventRow, Room room, WebhookNotice notice, Instant now) {
		if (notice.seatRef() == null || notice.peerId() == null) {
			return ignored(eventRow, room.id(), "malformed_participant");
		}
		Seat seat = this.store.seatByRef(notice.seatRef()).orElse(null);
		if (seat == null) {
			return ignored(eventRow, room.id(), "unknown_seat");
		}
		if (!seat.roomId().equals(room.id())) {
			return ignored(eventRow, room.id(), "seat_of_other_room");
		}
		Instant joinedAt = plausible(room, notice.joinedAt(), now);
		Instant leftAt = plausible(room, notice.leftAt(), now);
		boolean joined = notice.type() == Type.PARTICIPANT_JOINED;
		if (joinedAt == null || (!joined && (leftAt == null || leftAt.isBefore(joinedAt)))) {
			return ignored(eventRow, room.id(), "implausible_time");
		}
		boolean recorded = this.store.insertPresence(seat.id(), notice.peerId(), joinedAt, joined ? null : leftAt, "WEBHOOK", now);
		if (recorded && joined) {
			this.events.publishEvent(new ClassroomParticipantJoined(room.ownerType(), room.ownerId(), room.id(), seat.id(), seat.role(),
					seat.subjectUserId(), joinedAt));
			if (room.finished()) {
				// somebody is in a room the owner ended or cancelled (a token issued before): end it at the provider again
				afterCommit(() -> this.classroom.closeAtProvider(room));
			}
		}
		if (recorded && !joined && !ClassroomStore.OPEN.equals(room.status())) {
			// a late leave of a room whose session already ended: its usage changes
			this.usage.recompute(room, false);
		}
		return processed(eventRow, room.id());
	}

	/** {@code value} when it lies within a day of the room's life, else null. */
	private static Instant plausible(Room room, Instant value, Instant now) {
		if (value == null) {
			return null;
		}
		return (value.isBefore(room.createdAt().minus(PLAUSIBLE)) || value.isAfter(now.plus(PLAUSIBLE))) ? null : value;
	}

	private Outcome processed(UUID eventRow, UUID roomId) {
		this.jdbc.sql("update classroom_webhook_events set room_id = :room where id = :id")
			.param("room", roomId)
			.param("id", eventRow)
			.update();
		return Outcome.PROCESSED;
	}

	private Outcome ignored(UUID eventRow, UUID roomId, String outcome) {
		this.jdbc.sql("update classroom_webhook_events set status = 'IGNORED', outcome = :outcome, room_id = :room where id = :id")
			.param("outcome", outcome)
			.param("room", roomId)
			.param("id", eventRow)
			.update();
		return Outcome.IGNORED;
	}

	private static void afterCommit(Runnable action) {
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				action.run();
			}
		});
	}

}
