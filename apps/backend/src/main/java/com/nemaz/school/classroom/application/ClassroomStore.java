package com.nemaz.school.classroom.application;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.classroom.MediaFormat;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.common.id.Ids;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The classroom tables (SQL only; callers own the transactions). Never reads or writes a token; the display name is written by
 * {@link #recordJoin} and read by nobody but the data-subject hook's erasure (it clears it).
 */
@Component
class ClassroomStore {

	/** Room states. */
	static final String OPEN = "OPEN";

	static final String ENDED = "ENDED";

	static final String CLOSED = "CLOSED";

	static final String REVOKED = "REVOKED";

	private static final String ROOM_COLUMNS = """
			id, owner_type, owner_id, provider, provider_meeting_id, media_format, status, session_ids, created_at, ended_at, closed_at,
			provider_closed_at, reconciled_at""";

	private static final String SEAT_COLUMNS = """
			id, room_id, role, subject_user_id, seat_ref, provider_participant_id, provider_participant_ids, joins, revoked_at""";

	private final JdbcClient jdbc;

	ClassroomStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	record Room(UUID id, String ownerType, UUID ownerId, String provider, String meetingId, MediaFormat mediaFormat, String status,
			List<String> sessionIds, Instant createdAt, Instant endedAt, Instant closedAt, Instant providerClosedAt,
			Instant reconciledAt) {

		boolean finished() {
			return CLOSED.equals(this.status) || REVOKED.equals(this.status);
		}

		/** When open presence intervals end: the end of the live session or the room's close; null while it runs. */
		Instant closeAt() {
			if (OPEN.equals(this.status)) {
				return null;
			}
			return (this.endedAt != null) ? this.endedAt : this.closedAt;
		}

	}

	record Seat(UUID id, UUID roomId, SeatRole role, UUID subjectUserId, String seatRef, String participantId,
			List<String> participantIds, int joins, Instant revokedAt) {
	}

	record Presence(UUID seatId, String peerId, Instant joinedAt, Instant leftAt, String source) {
	}

	// ------------------------------------------------------------------------------------------------------------- rooms

	Optional<Room> room(String ownerType, UUID ownerId, boolean forUpdate) {
		return this.jdbc.sql("select " + ROOM_COLUMNS + " from classroom_rooms where owner_type = :type and owner_id = :owner"
				+ (forUpdate ? " for update" : ""))
			.param("type", ownerType)
			.param("owner", ownerId)
			.query(ClassroomStore::room)
			.optional();
	}

	Optional<Room> roomById(UUID id, boolean forUpdate) {
		return this.jdbc.sql("select " + ROOM_COLUMNS + " from classroom_rooms where id = :id" + (forUpdate ? " for update" : ""))
			.param("id", id)
			.query(ClassroomStore::room)
			.optional();
	}

	Optional<Room> roomByMeeting(String provider, String meetingId) {
		return this.jdbc.sql("select " + ROOM_COLUMNS
				+ " from classroom_rooms where provider = :provider and provider_meeting_id = :meeting for update")
			.param("provider", provider)
			.param("meeting", meetingId)
			.query(ClassroomStore::room)
			.optional();
	}

	/** Inserts the room of an owner unless it exists (a concurrent first join waits for the other's commit). */
	void insertRoomIfAbsent(String ownerType, UUID ownerId, String provider, MediaFormat format, Instant now) {
		this.jdbc.sql("""
				insert into classroom_rooms (id, owner_type, owner_id, provider, media_format, status, created_at)
				values (:id, :type, :owner, :provider, :format, 'OPEN', :now)
				on conflict (owner_type, owner_id) do nothing""")
			.param("id", Ids.newId())
			.param("type", ownerType)
			.param("owner", ownerId)
			.param("provider", provider)
			.param("format", format.name())
			.param("now", Timestamp.from(now))
			.update();
	}

	void setMeeting(UUID roomId, String meetingId) {
		this.jdbc.sql("update classroom_rooms set provider_meeting_id = :meeting where id = :id")
			.param("meeting", meetingId)
			.param("id", roomId)
			.update();
	}

	/** A later join in the window after the provider's session ended: the room is joinable again. */
	void reopen(UUID roomId) {
		this.jdbc.sql("update classroom_rooms set status = 'OPEN', ended_at = null where id = :id and status = 'ENDED'")
			.param("id", roomId)
			.update();
	}

	void sessionStarted(UUID roomId, String sessionId, Instant startedAt) {
		this.jdbc.sql("""
				update classroom_rooms
				set session_ids = case when :session::text is null or :session::text = any(session_ids) or cardinality(session_ids) >= 50
				                       then session_ids else array_append(session_ids, :session::text) end,
				    started_at = coalesce(started_at, :started),
				    status = case when status = 'ENDED' then 'OPEN' else status end,
				    ended_at = case when status = 'ENDED' then null else ended_at end
				where id = :id""")
			.param("session", sessionId)
			.param("started", (startedAt != null) ? Timestamp.from(startedAt) : null)
			.param("id", roomId)
			.update();
	}

	void sessionEnded(UUID roomId, String sessionId, Instant endedAt) {
		this.jdbc.sql("""
				update classroom_rooms
				set session_ids = case when :session::text is null or :session::text = any(session_ids) or cardinality(session_ids) >= 50
				                       then session_ids else array_append(session_ids, :session::text) end,
				    status = case when status = 'OPEN' then 'ENDED' else status end,
				    ended_at = case when status in ('OPEN', 'ENDED') then :ended else ended_at end
				where id = :id""")
			.param("session", sessionId)
			.param("ended", Timestamp.from(endedAt))
			.param("id", roomId)
			.update();
	}

	void close(UUID roomId, String status, Instant now) {
		this.jdbc.sql("""
				update classroom_rooms set status = :status, closed_at = coalesce(closed_at, :now),
				       ended_at = coalesce(ended_at, :now)
				where id = :id and status <> 'REVOKED' and status <> :status""")
			.param("status", status)
			.param("now", Timestamp.from(now))
			.param("id", roomId)
			.update();
	}

	void providerClosed(UUID roomId, Instant now) {
		this.jdbc.sql("update classroom_rooms set provider_closed_at = :now where id = :id and provider_closed_at is null")
			.param("now", Timestamp.from(now))
			.param("id", roomId)
			.update();
	}

	void reconciled(UUID roomId, Instant now) {
		this.jdbc.sql("update classroom_rooms set reconciled_at = :now where id = :id")
			.param("now", Timestamp.from(now))
			.param("id", roomId)
			.update();
	}

	/**
	 * Rooms to reconcile: created since {@code since}, not reconciled, and not running (a room still OPEN counts as over once it was
	 * created before {@code staleBefore}: its end notice was missed).
	 */
	List<UUID> roomsToReconcile(Instant since, Instant staleBefore) {
		return this.jdbc.sql("""
				select id from classroom_rooms
				where created_at >= :since and reconciled_at is null and provider_meeting_id is not null
				  and (status <> 'OPEN' or created_at < :stale)
				order by created_at limit 500""")
			.param("since", Timestamp.from(since))
			.param("stale", Timestamp.from(staleBefore))
			.query(UUID.class)
			.list();
	}

	/** Closed or cancelled rooms whose provider end was never confirmed. */
	List<UUID> roomsToCloseAtProvider() {
		return this.jdbc.sql("""
				select id from classroom_rooms
				where status in ('CLOSED', 'REVOKED') and provider_closed_at is null and provider_meeting_id is not null
				order by closed_at limit 500""")
			.query(UUID.class)
			.list();
	}

	// ------------------------------------------------------------------------------------------------------------- seats

	Optional<Seat> seat(UUID roomId, UUID subjectUserId, SeatRole role) {
		return this.jdbc.sql("select " + SEAT_COLUMNS
				+ " from classroom_seats where room_id = :room and subject_user_id = :subject and role = :role")
			.param("room", roomId)
			.param("subject", subjectUserId)
			.param("role", role.name())
			.query(ClassroomStore::seat)
			.optional();
	}

	Optional<Seat> seatForUpdate(UUID seatId) {
		return this.jdbc.sql("select " + SEAT_COLUMNS + " from classroom_seats where id = :id for update")
			.param("id", seatId)
			.query(ClassroomStore::seat)
			.optional();
	}

	Optional<Seat> seatByRef(String seatRef) {
		return this.jdbc.sql("select " + SEAT_COLUMNS + " from classroom_seats where seat_ref = :ref")
			.param("ref", seatRef)
			.query(ClassroomStore::seat)
			.optional();
	}

	List<Seat> seats(UUID roomId) {
		return this.jdbc.sql("select " + SEAT_COLUMNS + " from classroom_seats where room_id = :room order by created_at, id")
			.param("room", roomId)
			.query(ClassroomStore::seat)
			.list();
	}

	/** The seat of (room, person, role), created when absent with a fresh random reference. */
	Seat ensureSeat(UUID roomId, UUID subjectUserId, SeatRole role, String seatRef, Instant now) {
		this.jdbc.sql("""
				insert into classroom_seats (id, room_id, role, subject_user_id, seat_ref, created_at)
				values (:id, :room, :role, :subject, :ref, :now)
				on conflict (room_id, subject_user_id, role) where subject_user_id is not null do nothing""")
			.param("id", Ids.newId())
			.param("room", roomId)
			.param("role", role.name())
			.param("subject", subjectUserId)
			.param("ref", seatRef)
			.param("now", Timestamp.from(now))
			.update();
		return seat(roomId, subjectUserId, role).orElseThrow();
	}

	/** Records a minted participant (never its token) and the name the owner supplied. */
	void recordJoin(UUID seatId, String participantId, Instant tokenExpiresAt, String displayName, Instant now) {
		this.jdbc.sql("""
				update classroom_seats
				set provider_participant_id = :participant,
				    provider_participant_ids = array_append(provider_participant_ids, :participant::text),
				    token_expires_at = :expires, display_name = :name, joins = joins + 1, last_joined_at = :now
				where id = :id""")
			.param("participant", participantId)
			.param("expires", Timestamp.from(tokenExpiresAt))
			.param("name", displayName)
			.param("now", Timestamp.from(now))
			.param("id", seatId)
			.update();
	}

	int revokeSeats(UUID roomId, Instant now) {
		return this.jdbc.sql("update classroom_seats set revoked_at = :now where room_id = :room and revoked_at is null")
			.param("now", Timestamp.from(now))
			.param("room", roomId)
			.update();
	}

	// ---------------------------------------------------------------------------------------------------------- presence

	/** Appends a presence row; false when the same notice was recorded already. */
	boolean insertPresence(UUID seatId, String peerId, Instant joinedAt, Instant leftAt, String source, Instant now) {
		String conflict = "WEBHOOK".equals(source)
				? ((leftAt == null) ? "on conflict (seat_id, peer_id) where source = 'WEBHOOK' and left_at is null do nothing"
						: "on conflict (seat_id, peer_id) where source = 'WEBHOOK' and left_at is not null do nothing")
				: "on conflict (seat_id, joined_at) where source = 'REPORT' do nothing";
		return this.jdbc.sql("""
				insert into classroom_presence (id, seat_id, peer_id, joined_at, left_at, source, recorded_at)
				values (:id, :seat, :peer, :joined, :left, :source, :now)
				""" + conflict)
			.param("id", Ids.newId())
			.param("seat", seatId)
			.param("peer", peerId)
			.param("joined", Timestamp.from(joinedAt))
			.param("left", (leftAt != null) ? Timestamp.from(leftAt) : null)
			.param("source", source)
			.param("now", Timestamp.from(now))
			.update() == 1;
	}

	List<Presence> presence(UUID roomId) {
		return this.jdbc.sql("""
				select p.seat_id, p.peer_id, p.joined_at, p.left_at, p.source
				from classroom_presence p join classroom_seats s on s.id = p.seat_id
				where s.room_id = :room order by p.joined_at, p.id""")
			.param("room", roomId)
			.query((rs, i) -> new Presence(rs.getObject("seat_id", UUID.class), rs.getString("peer_id"),
					instant(rs, "joined_at"), instant(rs, "left_at"), rs.getString("source")))
			.list();
	}

	// ------------------------------------------------------------------------------------------------------------- usage

	void upsertUsage(UUID seatId, UUID roomId, long audioSeconds, long videoSeconds, long costMicroUsd, boolean reconciled,
			Instant now) {
		this.jdbc.sql("""
				insert into classroom_usage (seat_id, room_id, audio_seconds, video_seconds, estimated_cost_micro_usd, reconciled,
				                             computed_at, reconciled_at)
				values (:seat, :room, :audio, :video, :cost, :reconciled, :now, :reconciledAt)
				on conflict (seat_id) do update
				  set audio_seconds = excluded.audio_seconds, video_seconds = excluded.video_seconds,
				      estimated_cost_micro_usd = excluded.estimated_cost_micro_usd,
				      reconciled = classroom_usage.reconciled or excluded.reconciled,
				      reconciled_at = coalesce(classroom_usage.reconciled_at, excluded.reconciled_at),
				      computed_at = excluded.computed_at""")
			.param("seat", seatId)
			.param("room", roomId)
			.param("audio", audioSeconds)
			.param("video", videoSeconds)
			.param("cost", costMicroUsd)
			.param("reconciled", reconciled)
			.param("now", Timestamp.from(now))
			.param("reconciledAt", reconciled ? Timestamp.from(now) : null, java.sql.Types.TIMESTAMP)
			.update();
	}

	// ----------------------------------------------------------------------------------------------------------- mapping

	private static Room room(ResultSet rs, int row) throws SQLException {
		return new Room(rs.getObject("id", UUID.class), rs.getString("owner_type"), rs.getObject("owner_id", UUID.class),
				rs.getString("provider"), rs.getString("provider_meeting_id"), MediaFormat.valueOf(rs.getString("media_format")),
				rs.getString("status"), strings(rs.getArray("session_ids")), instant(rs, "created_at"), instant(rs, "ended_at"),
				instant(rs, "closed_at"), instant(rs, "provider_closed_at"), instant(rs, "reconciled_at"));
	}

	private static Seat seat(ResultSet rs, int row) throws SQLException {
		return new Seat(rs.getObject("id", UUID.class), rs.getObject("room_id", UUID.class), SeatRole.valueOf(rs.getString("role")),
				rs.getObject("subject_user_id", UUID.class), rs.getString("seat_ref"), rs.getString("provider_participant_id"),
				strings(rs.getArray("provider_participant_ids")), rs.getInt("joins"), instant(rs, "revoked_at"));
	}

	private static List<String> strings(Array array) throws SQLException {
		List<String> values = new ArrayList<>();
		if (array != null) {
			for (Object value : (Object[]) array.getArray()) {
				values.add((String) value);
			}
		}
		return List.copyOf(values);
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		Timestamp value = rs.getTimestamp(column);
		return (value != null) ? value.toInstant() : null;
	}

}
