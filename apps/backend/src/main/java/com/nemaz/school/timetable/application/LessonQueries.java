package com.nemaz.school.timetable.application;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherView;
import com.nemaz.school.timetable.application.TimetableModels.Lesson;
import com.nemaz.school.timetable.application.TimetableModels.LessonStatus;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The one SQL that turns the published timetable into the lessons of real dates: for every day of a window, the version that
 * applies that day (PUBLISHED or SUPERSEDED, {@code effective_from <= day <= effective_to}), its lessons on that weekday, and the
 * day's override. Views, "my day" and the calendar source all read through here, so they cannot disagree. Drafts never appear.
 * Times are the period's wall-clock times in the zone of the version's campus (else the school's) and become instants with
 * {@link LocalDateTime#atZone}, which settles daylight-saving gaps and overlaps. The caller decides <em>who</em> may see what by
 * passing a {@link Frag} (a class, a teacher, a room, the caller's own lessons or their children's); the query adds no access
 * rule of its own and never returns a lesson of an archived class.
 */
@Component
class LessonQueries {

	/** A boolean SQL condition over the aliases {@code e} (entry), {@code o} (override) and {@code c} (class), with its parameters. */
	record Frag(String sql, Map<String, Object> params) {

		static Frag byClass(UUID classId) {
			return new Frag("e.class_id = :f_class", Map.of("f_class", classId));
		}

		/** Lessons the person teaches, or takes over as a substitute. */
		static Frag teaching(UUID teacherId) {
			return new Frag("""
					(exists (select 1 from timetable_entry_teachers ft where ft.entry_id = e.id and ft.teacher_id = :f_teacher)
					 or o.substitute_teacher_id = :f_teacher)""", Map.of("f_teacher", teacherId));
		}

		/** Lessons held in the room on the day (a room change moves a lesson in or out). */
		static Frag room(UUID roomId) {
			return new Frag("coalesce(o.room_id, e.room_id) = :f_room", Map.of("f_room", roomId));
		}

		/** The lessons of the classes where one of the students is an ACTIVE member. */
		static Frag ofStudents(Collection<UUID> studentIds) {
			if (studentIds.isEmpty()) {
				return new Frag("false", Map.of());
			}
			return new Frag("""
					exists (select 1 from class_students fcs where fcs.class_id = e.class_id and fcs.status = 'ACTIVE'
					        and fcs.student_id in (:f_students))""", Map.of("f_students", List.copyOf(studentIds)));
		}

		/** The person's own lessons: the ones they teach or substitute, the ones of their own classes (a student), and their children's. */
		static Frag mine(UUID userId, Collection<UUID> childIds) {
			Frag teaching = teaching(userId);
			Frag children = ofStudents(childIds);
			Map<String, Object> params = new HashMap<>(teaching.params());
			params.putAll(children.params());
			params.put("f_me", userId);
			return new Frag("(" + teaching.sql() + " or " + children.sql() + " or exists (select 1 from class_students fme"
					+ " where fme.class_id = e.class_id and fme.status = 'ACTIVE' and fme.student_id = :f_me))", params);
		}

	}

	/** The result: the lessons and whether the cap cut the window short. */
	record Found(List<Lesson> lessons, boolean truncated) {
	}

	private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
	};

	private static final TypeReference<List<EntryTeacherView>> TEACHERS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final JsonMapper json;

	LessonQueries(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** The lessons of the school between two dates (inclusive), at most {@code cap}, ordered by date, start time and class. */
	Found lessons(UUID schoolId, LocalDate from, LocalDate to, Frag where, int cap) {
		List<Lesson> out = new ArrayList<>();
		this.jdbc.sql("""
				select e.id as entry_id, g.day, e.weekday, v.id as version_id, coalesce(vc.timezone, s.timezone) as tz,
				       p.id as period_id, p.period_no, p.label_i18n::text as labels, p.starts_at, p.ends_at,
				       e.class_id, c.name as class_name, e.subject_id, sub.name as subject_name,
				       coalesce(o.room_id, e.room_id) as room_id, coalesce(orr.name, r.name) as room_name,
				       o.override_type, o.substitute_teacher_id, su.display_name as substitute_name,
				       (select coalesce(json_agg(json_build_object('teacherId', t.teacher_id, 'displayName', u.display_name, 'role', t.role)
				                                 order by t.role desc, u.display_name, t.teacher_id), '[]'::json)::text
				        from timetable_entry_teachers t join users u on u.id = t.teacher_id where t.entry_id = e.id) as teachers
				from (select cast(d as date) as day from generate_series(cast(:from as date), cast(:to as date), interval '1 day') d) g
				join timetable_versions v on v.school_id = :school and v.status in ('PUBLISHED', 'SUPERSEDED')
				     and v.effective_from <= g.day and (v.effective_to is null or v.effective_to >= g.day)
				join timetable_entries e on e.timetable_version_id = v.id and e.weekday = cast(extract(isodow from g.day) as int)
				join bell_periods p on p.id = e.period_id
				join classes c on c.id = e.class_id and c.status = 'ACTIVE'
				join subjects sub on sub.id = e.subject_id
				join schools s on s.id = v.school_id
				left join campuses vc on vc.id = v.campus_id
				left join rooms r on r.id = e.room_id
				left join timetable_overrides o on o.entry_id = e.id and o.on_date = g.day
				left join rooms orr on orr.id = o.room_id
				left join users su on su.id = o.substitute_teacher_id
				where """ + " (" + where.sql() + """
				)
				order by g.day, p.starts_at, c.name, e.id
				limit :cap""")
			.param("from", from)
			.param("to", to)
			.param("school", schoolId)
			.param("cap", cap + 1)
			.params(where.params())
			.query((rs) -> {
				out.add(lesson(rs));
			});
		boolean truncated = out.size() > cap;
		return new Found(truncated ? List.copyOf(out.subList(0, cap)) : List.copyOf(out), truncated);
	}

	/** Whether the class has a lesson in a version that applies on the date (any weekday): the class is in a published timetable that day. */
	boolean classIsTimetabled(UUID schoolId, UUID classId, LocalDate date) {
		return this.jdbc.sql("""
				select exists (select 1 from timetable_versions v join timetable_entries e on e.timetable_version_id = v.id
				               join classes c on c.id = e.class_id and c.status = 'ACTIVE'
				               where v.school_id = :school and v.status in ('PUBLISHED', 'SUPERSEDED') and e.class_id = :class
				                 and v.effective_from <= :day and (v.effective_to is null or v.effective_to >= :day))""")
			.param("school", schoolId)
			.param("class", classId)
			.param("day", date)
			.query(Boolean.class)
			.single();
	}

	private Lesson lesson(java.sql.ResultSet rs) throws java.sql.SQLException {
		UUID entry = Rows.uuid(rs, "entry_id");
		LocalDate day = Rows.date(rs, "day");
		ZoneId zone = TimetableAccess.zoneOf(rs.getString("tz"));
		LocalTime starts = rs.getObject("starts_at", LocalTime.class);
		LocalTime ends = rs.getObject("ends_at", LocalTime.class);
		String override = rs.getString("override_type");
		LessonStatus status = (override == null) ? LessonStatus.SCHEDULED : switch (override) {
			case "CANCELLED" -> LessonStatus.CANCELLED;
			case "SUBSTITUTE" -> LessonStatus.SUBSTITUTED;
			default -> LessonStatus.ROOM_CHANGED;
		};
		return new Lesson(entry + "@" + day, entry, Rows.uuid(rs, "version_id"), day, rs.getInt("weekday"), Rows.uuid(rs, "period_id"),
				rs.getInt("period_no"), this.json.readValue(rs.getString("labels"), LABELS), starts, ends,
				LocalDateTime.of(day, starts).atZone(zone).toInstant(), LocalDateTime.of(day, ends).atZone(zone).toInstant(), zone.getId(),
				Rows.uuid(rs, "class_id"), rs.getString("class_name"), Rows.uuid(rs, "subject_id"), rs.getString("subject_name"),
				Rows.uuid(rs, "room_id"), rs.getString("room_name"), this.json.readValue(rs.getString("teachers"), TEACHERS), status,
				Rows.uuid(rs, "substitute_teacher_id"), rs.getString("substitute_name"));
	}

}
