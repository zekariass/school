package com.nemaz.school.timetable.application;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.timetable.TimetableLessonChanged;
import com.nemaz.school.timetable.application.TimetableModels.OverrideReason;
import com.nemaz.school.timetable.application.TimetableModels.OverrideRequest;
import com.nemaz.school.timetable.application.TimetableModels.OverrideType;
import com.nemaz.school.timetable.application.TimetableModels.OverrideView;
import com.nemaz.school.timetable.application.TimetableModels.VersionStatus;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-date changes of a published lesson (Database_Design §4.30): a substitute teacher, a cancelled lesson or another room, for
 * one date. The published version stays as it is. Callers authorize ({@code school.timetable.manage}). Rules:
 * <ul>
 * <li>the lesson belongs to a PUBLISHED or SUPERSEDED version, the date is today or later in the school's (campus's) zone, inside
 * the days the version applies to and on the lesson's weekday; one override per lesson and date (409
 * {@code timetable.override_exists});</li>
 * <li>a substitute is an ACTIVE teacher who does not teach the lesson and is free for its time that day (no other lesson of the
 * published timetable that overlaps it and has not been cancelled or handed on, no other substitution); a new room is active and
 * free for the lesson's time that day;</li>
 * <li>{@code reasonCode} (ABSENCE, EVENT, EXAM, OTHER) stays in the school's records: it is never in a notification, an event or
 * the audit entry.</li>
 * </ul>
 * Adding or removing an override publishes {@link TimetableLessonChanged} (ids and the date), which notifies the substitute and
 * the class's guardians generically.
 */
@Service
@Transactional
public class OverrideService {

	private static final int MAX_WINDOW_DAYS = 92;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	private final TimetableAccess access;

	private final ApplicationEventPublisher events;

	OverrideService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups, TimetableAccess access, ApplicationEventPublisher events) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
		this.access = access;
		this.events = events;
	}

	private record Target(UUID id, UUID classId, UUID subjectId, UUID roomId, int weekday, UUID campusId, VersionStatus status,
			LocalDate effectiveFrom, LocalDate effectiveTo, LocalTime startsAt, LocalTime endsAt) {
	}

	public OverrideView create(UUID schoolId, OverrideRequest r) {
		Target t = this.jdbc.sql("""
				select e.id, e.class_id, e.subject_id, e.room_id, e.weekday, v.campus_id, v.status, v.effective_from, v.effective_to,
				       p.starts_at, p.ends_at
				from timetable_entries e join timetable_versions v on v.id = e.timetable_version_id
				join bell_periods p on p.id = e.period_id where e.id = :id and e.school_id = :school""")
			.param("id", r.entryId())
			.param("school", schoolId)
			.query((rs, i) -> new Target(Rows.uuid(rs, "id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"), Rows.uuid(rs, "room_id"),
					rs.getInt("weekday"), Rows.uuid(rs, "campus_id"), VersionStatus.valueOf(rs.getString("status")),
					Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"), rs.getObject("starts_at", LocalTime.class),
					rs.getObject("ends_at", LocalTime.class)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.entry_not_found"));
		if (t.status() != VersionStatus.PUBLISHED && t.status() != VersionStatus.SUPERSEDED) {
			throw ApiException.conflict("timetable.version_not_published");
		}
		ZoneId zone = this.access.zone(schoolId, t.campusId());
		LocalDate date = r.onDate();
		if (date.isBefore(this.access.today(zone))) {
			throw ApiException.conflict("timetable.override_in_past");
		}
		if (date.isBefore(t.effectiveFrom()) || (t.effectiveTo() != null && date.isAfter(t.effectiveTo()))) {
			throw ApiException.conflict("timetable.override_outside_effect");
		}
		if (date.getDayOfWeek() != DayOfWeek.of(t.weekday())) {
			throw ApiException.badRequest("timetable.override_weekday_mismatch");
		}
		switch (r.type()) {
			case SUBSTITUTE -> checkSubstitute(schoolId, t, date, r);
			case ROOM_CHANGE -> checkRoom(schoolId, t, date, r);
			case CANCELLED -> {
				if (r.substituteTeacherId() != null || r.roomId() != null) {
					throw ApiException.badRequest("timetable.override_invalid");
				}
			}
		}
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into timetable_overrides (id, school_id, entry_id, on_date, override_type, substitute_teacher_id, room_id, reason_code, created_by)
					values (:id, :school, :entry, :date, :type, :substitute, :room, :reason, :by)""")
				.param("id", id)
				.param("school", schoolId)
				.param("entry", r.entryId())
				.param("date", date)
				.param("type", r.type().name())
				.param("substitute", (r.type() == OverrideType.SUBSTITUTE) ? r.substituteTeacherId() : null)
				.param("room", (r.type() == OverrideType.ROOM_CHANGE) ? r.roomId() : null)
				.param("reason", (r.reasonCode() != null) ? r.reasonCode().name() : null)
				.param("by", CurrentUser.currentId())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_timetable_override_entry_date")) {
				throw ApiException.conflict("timetable.override_exists");
			}
			throw ex;
		}
		this.audit.record(AuditEntry.of("timetable.override.create", AuditOutcome.SUCCESS)
			.target("timetable_override", id)
			.school(schoolId)
			.metadata("entryId", r.entryId().toString())
			.metadata("date", date.toString())
			.metadata("type", r.type().name()));
		this.events.publishEvent(new TimetableLessonChanged(id, schoolId, r.entryId(), date,
				(r.type() == OverrideType.SUBSTITUTE) ? r.substituteTeacherId() : null, false));
		return view(id);
	}

	public void delete(UUID schoolId, UUID overrideId) {
		OverrideView o = this.jdbc.sql("""
				select o.id, o.entry_id, e.class_id, e.subject_id, o.on_date, o.override_type, o.substitute_teacher_id, o.room_id, o.reason_code,
				       o.created_by, v.campus_id
				from timetable_overrides o join timetable_entries e on e.id = o.entry_id join timetable_versions v on v.id = e.timetable_version_id
				where o.id = :id and o.school_id = :school for update of o""")
			.param("id", overrideId)
			.param("school", schoolId)
			.query(OverrideService::view)
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.override_not_found"));
		UUID campus = this.jdbc.sql("select v.campus_id from timetable_entries e join timetable_versions v on v.id = e.timetable_version_id where e.id = :id")
			.param("id", o.entryId())
			.query((rs, i) -> new UUID[] { Rows.uuid(rs, "campus_id") })
			.single()[0];
		if (o.onDate().isBefore(this.access.today(this.access.zone(schoolId, campus)))) {
			throw ApiException.conflict("timetable.override_in_past");
		}
		this.jdbc.sql("delete from timetable_overrides where id = :id").param("id", overrideId).update();
		this.audit.record(AuditEntry.of("timetable.override.delete", AuditOutcome.SUCCESS)
			.target("timetable_override", overrideId)
			.school(schoolId)
			.metadata("entryId", o.entryId().toString())
			.metadata("date", o.onDate().toString())
			.metadata("type", o.type().name()));
		this.events.publishEvent(new TimetableLessonChanged(overrideId, schoolId, o.entryId(), o.onDate(), o.substituteTeacherId(), true));
	}

	@Transactional(readOnly = true)
	public List<OverrideView> list(UUID schoolId, LocalDate from, LocalDate to, UUID classId) {
		LocalDate start = (from != null) ? from : this.access.today(this.access.zone(schoolId, null));
		LocalDate end = (to != null) ? to : start.plusDays(30);
		if (end.isBefore(start)) {
			throw ApiException.badRequest("timetable.window_invalid");
		}
		if (start.plusDays(MAX_WINDOW_DAYS).isBefore(end)) {
			throw ApiException.badRequest("timetable.window_too_large");
		}
		return this.jdbc.sql("""
				select o.id, o.entry_id, e.class_id, e.subject_id, o.on_date, o.override_type, o.substitute_teacher_id, o.room_id, o.reason_code, o.created_by
				from timetable_overrides o join timetable_entries e on e.id = o.entry_id
				where o.school_id = :school and o.on_date between :from and :to and (cast(:class as uuid) is null or e.class_id = cast(:class as uuid))
				order by o.on_date, o.id limit 500""")
			.param("school", schoolId)
			.param("from", start)
			.param("to", end)
			.param("class", classId)
			.query(OverrideService::view)
			.list();
	}

	// --- rules ----------------------------------------------------------------------------------

	private void checkSubstitute(UUID schoolId, Target t, LocalDate date, OverrideRequest r) {
		UUID sub = r.substituteTeacherId();
		if (sub == null || r.roomId() != null || !this.lookups.allActiveTeachers(schoolId, List.of(sub))) {
			throw ApiException.badRequest("timetable.substitute_invalid");
		}
		boolean teachesIt = this.jdbc.sql("select exists (select 1 from timetable_entry_teachers where entry_id = :e and teacher_id = :t)")
			.param("e", t.id())
			.param("t", sub)
			.query(Boolean.class)
			.single();
		if (teachesIt) {
			throw ApiException.badRequest("timetable.substitute_invalid");
		}
		boolean busy = this.jdbc.sql("""
				select exists (
				  select 1 from timetable_entry_teachers et
				  join timetable_entries e2 on e2.id = et.entry_id
				  join timetable_versions v2 on v2.id = e2.timetable_version_id
				  join bell_periods p2 on p2.id = e2.period_id
				  left join timetable_overrides o2 on o2.entry_id = e2.id and o2.on_date = :date
				  where et.teacher_id = :sub and v2.school_id = :school and v2.status in ('PUBLISHED', 'SUPERSEDED')
				    and v2.effective_from <= :date and (v2.effective_to is null or v2.effective_to >= :date)
				    and e2.weekday = :weekday and (o2.id is null or o2.override_type = 'ROOM_CHANGE')
				    and p2.starts_at < :ends and p2.ends_at > :starts
				) or exists (
				  select 1 from timetable_overrides o3 join timetable_entries e3 on e3.id = o3.entry_id
				  join bell_periods p3 on p3.id = e3.period_id
				  where o3.school_id = :school and o3.on_date = :date and o3.substitute_teacher_id = :sub
				    and p3.starts_at < :ends and p3.ends_at > :starts
				)""")
			.param("sub", sub)
			.param("school", schoolId)
			.param("date", date)
			.param("weekday", t.weekday())
			.param("starts", t.startsAt())
			.param("ends", t.endsAt())
			.query(Boolean.class)
			.single();
		if (busy) {
			throw ApiException.conflict("timetable.substitute_busy");
		}
	}

	private void checkRoom(UUID schoolId, Target t, LocalDate date, OverrideRequest r) {
		UUID room = r.roomId();
		if (room == null || r.substituteTeacherId() != null || room.equals(t.roomId())) {
			throw ApiException.badRequest("timetable.room_invalid");
		}
		boolean ok = this.jdbc.sql("select exists (select 1 from rooms where id = :r and school_id = :s and is_active)")
			.param("r", room)
			.param("s", schoolId)
			.query(Boolean.class)
			.single();
		if (!ok) {
			throw ApiException.badRequest("timetable.room_invalid");
		}
		boolean busy = this.jdbc.sql("""
				select exists (
				  select 1 from timetable_entries e2
				  join timetable_versions v2 on v2.id = e2.timetable_version_id
				  join bell_periods p2 on p2.id = e2.period_id
				  left join timetable_overrides o2 on o2.entry_id = e2.id and o2.on_date = :date
				  where v2.school_id = :school and v2.status in ('PUBLISHED', 'SUPERSEDED')
				    and v2.effective_from <= :date and (v2.effective_to is null or v2.effective_to >= :date)
				    and e2.weekday = :weekday and e2.id <> :entry and coalesce(o2.room_id, e2.room_id) = :room
				    and (o2.id is null or o2.override_type <> 'CANCELLED')
				    and p2.starts_at < :ends and p2.ends_at > :starts
				)""")
			.param("room", room)
			.param("school", schoolId)
			.param("date", date)
			.param("weekday", t.weekday())
			.param("entry", t.id())
			.param("starts", t.startsAt())
			.param("ends", t.endsAt())
			.query(Boolean.class)
			.single();
		if (busy) {
			throw ApiException.conflict("timetable.room_busy");
		}
	}

	private OverrideView view(UUID id) {
		return this.jdbc.sql("""
				select o.id, o.entry_id, e.class_id, e.subject_id, o.on_date, o.override_type, o.substitute_teacher_id, o.room_id, o.reason_code, o.created_by
				from timetable_overrides o join timetable_entries e on e.id = o.entry_id where o.id = :id""")
			.param("id", id)
			.query(OverrideService::view)
			.single();
	}

	private static OverrideView view(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		String reason = rs.getString("reason_code");
		return new OverrideView(Rows.uuid(rs, "id"), Rows.uuid(rs, "entry_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
				Rows.date(rs, "on_date"), OverrideType.valueOf(rs.getString("override_type")), Rows.uuid(rs, "substitute_teacher_id"),
				Rows.uuid(rs, "room_id"), (reason != null) ? OverrideReason.valueOf(reason) : null, Rows.uuid(rs, "created_by"));
	}

}
