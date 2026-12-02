package com.nemaz.school.timetable.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableModels.RequirementRequest;
import com.nemaz.school.timetable.application.TimetableModels.RequirementView;
import com.nemaz.school.timetable.application.TimetableModels.RoomType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The weekly periods a class needs per subject ({@code subject_period_requirements}, Database_Design §4.30): the target the
 * coverage check of the builder compares the placed lessons with. One row per class and subject; the subject must be one of the
 * class's own subjects and the optional teacher an ACTIVE teacher of the school. Callers authorize ({@code school.timetable.manage}
 * to write, members read).
 */
@Service
@Transactional
public class RequirementService {

	private static final String SELECT = """
			select id, class_id, subject_id, teacher_id, periods_per_week, max_per_day, needs_double, room_type
			from subject_period_requirements""";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	RequirementService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
	}

	@Transactional(readOnly = true)
	public List<RequirementView> list(UUID schoolId, UUID classId) {
		return this.jdbc.sql(SELECT + " where school_id = :school and (cast(:class as uuid) is null or class_id = cast(:class as uuid)) order by class_id, subject_id")
			.param("school", schoolId)
			.param("class", classId)
			.query(RequirementService::view)
			.list();
	}

	/** Creates the requirement or replaces the one of the same class and subject. */
	public RequirementView set(UUID schoolId, RequirementRequest r) {
		boolean classOk = this.jdbc.sql("select exists (select 1 from classes where id = :c and school_id = :s and status = 'ACTIVE')")
			.param("c", r.classId())
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (!classOk) {
			throw ApiException.badRequest("timetable.class_invalid");
		}
		boolean subjectOk = this.jdbc.sql("""
				select exists (select 1 from class_subjects cs join subjects s on s.id = cs.subject_id
				  where cs.class_id = :c and cs.subject_id = :sub and cs.school_id = :s and s.is_active)""")
			.param("c", r.classId())
			.param("sub", r.subjectId())
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (!subjectOk) {
			throw ApiException.badRequest("timetable.subject_invalid");
		}
		if (r.teacherId() != null && !this.lookups.allActiveTeachers(schoolId, List.of(r.teacherId()))) {
			throw ApiException.badRequest("timetable.teacher_invalid");
		}
		int perWeek = r.periodsPerWeek();
		int perDay = (r.maxPerDay() != null) ? r.maxPerDay() : 2;
		this.jdbc.sql("""
				insert into subject_period_requirements (id, school_id, class_id, subject_id, teacher_id, periods_per_week, max_per_day,
				                                         needs_double, room_type)
				values (:id, :school, :class, :subject, :teacher, :week, :day, :double, :roomType)
				on conflict (class_id, subject_id) do update set teacher_id = excluded.teacher_id, periods_per_week = excluded.periods_per_week,
				  max_per_day = excluded.max_per_day, needs_double = excluded.needs_double, room_type = excluded.room_type,
				  updated_at = now(), version = subject_period_requirements.version + 1""")
			.param("id", Ids.newId())
			.param("school", schoolId)
			.param("class", r.classId())
			.param("subject", r.subjectId())
			.param("teacher", r.teacherId())
			.param("week", perWeek)
			.param("day", perDay)
			.param("double", Boolean.TRUE.equals(r.needsDouble()))
			.param("roomType", (r.roomType() != null) ? r.roomType().name() : null)
			.update();
		RequirementView view = this.jdbc.sql(SELECT + " where class_id = :class and subject_id = :subject")
			.param("class", r.classId())
			.param("subject", r.subjectId())
			.query(RequirementService::view)
			.single();
		this.audit.record(AuditEntry.of("timetable.requirement.set", AuditOutcome.SUCCESS)
			.target("subject_period_requirement", view.id())
			.school(schoolId)
			.metadata("periodsPerWeek", perWeek));
		return view;
	}

	public void delete(UUID schoolId, UUID requirementId) {
		int rows = this.jdbc.sql("delete from subject_period_requirements where id = :id and school_id = :school")
			.param("id", requirementId)
			.param("school", schoolId)
			.update();
		if (rows == 0) {
			throw ApiException.notFound("timetable.requirement_not_found");
		}
		this.audit.record(AuditEntry.of("timetable.requirement.delete", AuditOutcome.SUCCESS)
			.target("subject_period_requirement", requirementId)
			.school(schoolId));
	}

	private static RequirementView view(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		String roomType = rs.getString("room_type");
		return new RequirementView(Rows.uuid(rs, "id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"), Rows.uuid(rs, "teacher_id"),
				rs.getInt("periods_per_week"), rs.getInt("max_per_day"), rs.getBoolean("needs_double"),
				(roomType != null) ? RoomType.valueOf(roomType) : null);
	}

}
