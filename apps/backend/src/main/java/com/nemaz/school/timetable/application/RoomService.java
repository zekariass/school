package com.nemaz.school.timetable.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableModels.RoomRequest;
import com.nemaz.school.timetable.application.TimetableModels.RoomType;
import com.nemaz.school.timetable.application.TimetableModels.RoomUpdateRequest;
import com.nemaz.school.timetable.application.TimetableModels.RoomView;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rooms of a school (Database_Design §4.30). Callers authorize ({@code school.timetable.manage} to write, members read). A room
 * name is unique among the active rooms of the school (case-insensitive); a room is deactivated, never deleted, because lessons
 * and published versions point at it.
 */
@Service
@Transactional
public class RoomService {

	private static final String SELECT = "select id, campus_id, name, room_type, capacity, is_active from rooms";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	RoomService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
	}

	@Transactional(readOnly = true)
	public List<RoomView> list(UUID schoolId) {
		return this.jdbc.sql(SELECT + " where school_id = :school order by is_active desc, lower(name), id")
			.param("school", schoolId)
			.query(RoomService::room)
			.list();
	}

	public RoomView create(UUID schoolId, RoomRequest r) {
		this.lookups.requireCampus(schoolId, r.campusId());
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into rooms (id, school_id, campus_id, name, room_type, capacity) values (:id, :school, :campus, :name, :type, :capacity)""")
				.param("id", id)
				.param("school", schoolId)
				.param("campus", r.campusId())
				.param("name", r.name().trim())
				.param("type", ((r.roomType() != null) ? r.roomType() : RoomType.CLASSROOM).name())
				.param("capacity", r.capacity())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw nameTaken(ex);
		}
		this.audit.record(AuditEntry.of("timetable.room.create", AuditOutcome.SUCCESS).target("room", id).school(schoolId));
		return get(schoolId, id);
	}

	public RoomView update(UUID schoolId, UUID roomId, RoomUpdateRequest r) {
		RoomView before = get(schoolId, roomId);
		this.lookups.requireCampus(schoolId, r.campusId());
		try {
			this.jdbc.sql("""
					update rooms set name = :name, campus_id = :campus, room_type = :type, capacity = :capacity, is_active = :active,
					       updated_at = now(), version = version + 1 where id = :id""")
				.param("name", (r.name() != null && !r.name().isBlank()) ? r.name().trim() : before.name())
				.param("campus", (r.campusId() != null) ? r.campusId() : before.campusId())
				.param("type", ((r.roomType() != null) ? r.roomType() : before.roomType()).name())
				.param("capacity", (r.capacity() != null) ? r.capacity() : before.capacity())
				.param("active", (r.active() != null) ? r.active() : before.active())
				.param("id", roomId)
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw nameTaken(ex);
		}
		this.audit.record(AuditEntry.of("timetable.room.update", AuditOutcome.SUCCESS)
			.target("room", roomId)
			.school(schoolId)
			.metadata("active", (r.active() != null) ? r.active() : before.active()));
		return get(schoolId, roomId);
	}

	@Transactional(readOnly = true)
	public RoomView get(UUID schoolId, UUID roomId) {
		return this.jdbc.sql(SELECT + " where id = :id and school_id = :school")
			.param("id", roomId)
			.param("school", schoolId)
			.query(RoomService::room)
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.room_not_found"));
	}

	private static ApiException nameTaken(DataIntegrityViolationException ex) {
		if (Constraints.violated(ex, "ux_rooms_name")) {
			return ApiException.conflict("timetable.room_name_taken");
		}
		throw ex;
	}

	private static RoomView room(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new RoomView(Rows.uuid(rs, "id"), Rows.uuid(rs, "campus_id"), rs.getString("name"), RoomType.valueOf(rs.getString("room_type")),
				Rows.integer(rs, "capacity"), rs.getBoolean("is_active"));
	}

}
