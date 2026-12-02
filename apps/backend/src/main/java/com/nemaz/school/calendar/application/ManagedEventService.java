package com.nemaz.school.calendar.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.calendar.ManagedCalendarEvents;
import com.nemaz.school.calendar.application.CalendarModels.EventScope;
import com.nemaz.school.calendar.application.CalendarModels.EventType;
import com.nemaz.school.calendar.application.EventSchedule.Schedule;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ManagedCalendarEvents}: all-day school, campus and grade-level events whose source is another module's data. The
 * rules are the calendar's own: the zone is the campus's (else the school's), the days are validated by {@link EventSchedule}
 * (inclusive dates, at most 366 days, stored with the instants of the start of the first day and of the day after the last), the
 * text is cleaned plain text, and the calendar must be switched on to create. The audit entries carry ids, scope and type, never
 * the title or the text; no notification is sent from here.
 */
@Service
class ManagedEventService implements ManagedCalendarEvents {

	private final JdbcClient jdbc;

	private final EventSchedule schedules;

	private final EventAudiences audiences;

	private final CalendarSettings settings;

	private final AuditLog audit;

	private final Clock clock;

	ManagedEventService(JdbcClient jdbc, EventSchedule schedules, EventAudiences audiences, CalendarSettings settings, AuditLog audit,
			Clock clock) {
		this.jdbc = jdbc;
		this.schedules = schedules;
		this.audiences = audiences;
		this.settings = settings;
		this.audit = audit;
		this.clock = clock;
	}

	/** The checked values of a spec, as stored. */
	private record Prepared(EventScope scope, EventType type, String title, String description, Schedule when) {
	}

	@Override
	@Transactional
	public UUID create(String owner, UUID actorId, Spec spec) {
		requireOwner(owner);
		if (!this.settings.enabled(spec.schoolId())) {
			throw ApiException.forbidden("calendar.feature_disabled");
		}
		Prepared p = prepare(spec);
		UUID id = Ids.newId();
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				insert into events (id, scope_type, school_id, campus_id, grade_level_id, event_type, title, description, start_at, end_at,
				                    timezone, all_day, start_date, end_date, created_by, managed_by, created_at, updated_at)
				values (:id, :scope, :school, :campus, :grade, :type, :title, :description, :start, :end, :zone, true, :startDate,
				        :endDate, :actor, :owner, :now, :now)""")
			.param("id", id)
			.param("scope", p.scope().name())
			.param("school", spec.schoolId())
			.param("campus", spec.campusId())
			.param("grade", spec.gradeLevelId())
			.param("type", p.type().name())
			.param("title", p.title())
			.param("description", p.description())
			.param("start", Timestamp.from(p.when().startAt()))
			.param("end", Timestamp.from(p.when().endAt()))
			.param("zone", p.when().zone().getId())
			.param("startDate", p.when().startDate())
			.param("endDate", p.when().endDate())
			.param("actor", actorId)
			.param("owner", owner)
			.param("now", now)
			.update();
		record("event.managed.create", id, spec.schoolId(), owner, p);
		return id;
	}

	@Override
	@Transactional
	public Outcome update(String owner, UUID eventId, Spec spec) {
		requireOwner(owner);
		if (!exists(owner, spec.schoolId(), eventId)) {
			return Outcome.MISSING;
		}
		Prepared p = prepare(spec);
		// idempotent: the same spec again writes nothing (no new version, no new audit entry)
		boolean same = this.jdbc.sql("""
				select exists (select 1 from events where id = :id and scope_type = :scope and campus_id is not distinct from :campus
				  and grade_level_id is not distinct from :grade and event_type = :type and title = :title
				  and description is not distinct from :description and start_at = :start and end_at = :end and timezone = :zone
				  and start_date = :startDate and end_date = :endDate and status = 'SCHEDULED')""")
			.param("id", eventId)
			.param("scope", p.scope().name())
			.param("campus", spec.campusId())
			.param("grade", spec.gradeLevelId())
			.param("type", p.type().name())
			.param("title", p.title())
			.param("description", p.description())
			.param("start", Timestamp.from(p.when().startAt()))
			.param("end", Timestamp.from(p.when().endAt()))
			.param("zone", p.when().zone().getId())
			.param("startDate", p.when().startDate())
			.param("endDate", p.when().endDate())
			.query(Boolean.class)
			.single();
		if (same) {
			return Outcome.UNCHANGED;
		}
		this.jdbc.sql("""
				update events set scope_type = :scope, campus_id = :campus, grade_level_id = :grade, event_type = :type, title = :title,
				       description = :description, start_at = :start, end_at = :end, timezone = :zone, start_date = :startDate,
				       end_date = :endDate, status = 'SCHEDULED', cancelled_at = null, cancelled_by = null, cancellation_reason = null,
				       updated_at = :now, version = version + 1
				where id = :id and managed_by = :owner and school_id = :school and deleted_at is null""")
			.param("scope", p.scope().name())
			.param("campus", spec.campusId())
			.param("grade", spec.gradeLevelId())
			.param("type", p.type().name())
			.param("title", p.title())
			.param("description", p.description())
			.param("start", Timestamp.from(p.when().startAt()))
			.param("end", Timestamp.from(p.when().endAt()))
			.param("zone", p.when().zone().getId())
			.param("startDate", p.when().startDate())
			.param("endDate", p.when().endDate())
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", eventId)
			.param("owner", owner)
			.param("school", spec.schoolId())
			.update();
		record("event.managed.update", eventId, spec.schoolId(), owner, p);
		return Outcome.CHANGED;
	}

	@Override
	@Transactional
	public boolean remove(String owner, UUID schoolId, UUID eventId) {
		requireOwner(owner);
		int rows = this.jdbc.sql("""
				update events set deleted_at = :now, updated_at = :now, version = version + 1
				where id = :id and managed_by = :owner and school_id = :school and deleted_at is null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", eventId)
			.param("owner", owner)
			.param("school", schoolId)
			.update();
		if (rows == 0) {
			return false;
		}
		this.audit.record(AuditEntry.of("event.managed.remove", AuditOutcome.SUCCESS)
			.target("event", eventId)
			.school(schoolId)
			.metadata("managedBy", owner));
		return true;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean exists(String owner, UUID schoolId, UUID eventId) {
		return this.jdbc.sql("""
				select exists (select 1 from events where id = :id and managed_by = :owner and school_id = :school and deleted_at is null)""")
			.param("id", eventId)
			.param("owner", owner)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	@Override
	@Transactional(readOnly = true)
	public Set<UUID> audience(UUID schoolId, UUID campusId) {
		return (campusId == null) ? this.audiences.audience(EventScope.SCHOOL, schoolId, schoolId)
				: this.audiences.audience(EventScope.CAMPUS, schoolId, campusId);
	}

	// --- helpers ------------------------------------------------------------------------------

	private static void requireOwner(String owner) {
		if (owner == null || owner.isBlank()) {
			throw new IllegalArgumentException("a managed event needs its owner");
		}
	}

	private Prepared prepare(Spec spec) {
		if (spec.campusId() != null && spec.gradeLevelId() != null) {
			throw ApiException.badRequest("event.scope_invalid");
		}
		if (spec.campusId() != null) {
			this.jdbc.sql("select 1 from campuses where id = :id and school_id = :school")
				.param("id", spec.campusId())
				.param("school", spec.schoolId())
				.query(Integer.class)
				.optional()
				.orElseThrow(() -> ApiException.badRequest("event.scope_invalid"));
		}
		if (spec.gradeLevelId() != null) {
			this.jdbc.sql("select 1 from grade_levels where id = :id and school_id = :school")
				.param("id", spec.gradeLevelId())
				.param("school", spec.schoolId())
				.query(Integer.class)
				.optional()
				.orElseThrow(() -> ApiException.badRequest("event.scope_invalid"));
		}
		EventScope scope = (spec.campusId() != null) ? EventScope.CAMPUS
				: (spec.gradeLevelId() != null) ? EventScope.GRADE_LEVEL : EventScope.SCHOOL;
		EventType type = switch (spec.kind()) {
			case SCHOOL_EVENT -> EventType.SCHOOL_EVENT;
			case EXAM -> EventType.EXAM;
			case OTHER -> EventType.OTHER;
		};
		ZoneId zone = this.schedules.zoneOfSchool(spec.schoolId(), spec.campusId());
		Schedule when = EventSchedule.of(true, null, null, spec.startDate(), spec.endDate(), zone, null);
		return new Prepared(scope, type, EventSchedule.title(spec.title()), EventSchedule.description(spec.description()), when);
	}

	private void record(String action, UUID eventId, UUID schoolId, String owner, Prepared p) {
		this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS)
			.target("event", eventId)
			.school(schoolId)
			.metadata("managedBy", owner)
			.metadata("scope", p.scope().name())
			.metadata("type", p.type().name()));
	}

}
