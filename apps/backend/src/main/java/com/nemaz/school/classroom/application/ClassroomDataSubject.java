package com.nemaz.school.classroom.application;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The classroom's data-subject hook. The classroom holds, per seat of the person (a tutor's HOST seat, an adult's LEARNER or
 * OBSERVER seat): the role, the owner object it belongs to, when it was created and joined, and the verified presence times. The
 * first name shown on a LEARNER seat may be a child's: it is never exported (the owner's own data, the learner, is exported by the
 * owner module), and it is cleared on erasure.
 * <p>
 * <b>Erasure</b> unlinks the person: every seat of theirs loses its user id and its name and is revoked (no further join). Presence
 * and usage stay, attached to a seat that no longer names anybody (they hold no personal data: provider peer ids and times), for the
 * lesson's settlement and the platform's cost reports. Rooms are not school data, so no legal hold of a school applies.
 */
@Component
class ClassroomDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final java.time.Clock clock;

	ClassroomDataSubject(JdbcClient jdbc, java.time.Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "classroom";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		List<Map<String, Object>> seats = this.jdbc.sql("""
				select s.id, s.role, s.created_at, s.last_joined_at, s.revoked_at, r.owner_type, r.owner_id
				from classroom_seats s join classroom_rooms r on r.id = s.room_id
				where s.subject_user_id = :id order by s.created_at, s.id""")
			.param("id", subject.userId())
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("seatId", rs.getObject("id", UUID.class).toString());
				row.put("role", rs.getString("role"));
				row.put("lessonType", rs.getString("owner_type"));
				row.put("lessonId", rs.getObject("owner_id", UUID.class).toString());
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				put(row, "lastJoinedAt", rs.getTimestamp("last_joined_at"));
				put(row, "revokedAt", rs.getTimestamp("revoked_at"));
				return row;
			})
			.list();
		for (Map<String, Object> seat : seats) {
			seat.put("presence", this.jdbc.sql("""
					select joined_at, left_at from classroom_presence where seat_id = :seat order by joined_at, id""")
				.param("seat", UUID.fromString((String) seat.get("seatId")))
				.query((rs, i) -> {
					Map<String, Object> interval = new LinkedHashMap<>();
					interval.put("joinedAt", rs.getTimestamp("joined_at").toInstant().toString());
					put(interval, "leftAt", rs.getTimestamp("left_at"));
					return interval;
				})
				.list());
		}
		if (seats.isEmpty()) {
			return ExportSection.empty(module());
		}
		return new ExportSection(module(), Map.of("seats", seats));
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		int changed = this.jdbc.sql("""
				update classroom_seats
				set subject_user_id = null, display_name = null, revoked_at = coalesce(revoked_at, :now)
				where subject_user_id = :id""")
			.param("id", context.subjectUserId())
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
		return (changed > 0) ? ErasureResult.erased() : ErasureResult.nothingHeld();
	}

	private static void put(Map<String, Object> row, String key, Timestamp value) {
		if (value != null) {
			row.put(key, value.toInstant().toString());
		}
	}

}
