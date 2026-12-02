package com.nemaz.school.timetable.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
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
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.timetable.TimetablePublished;
import com.nemaz.school.timetable.application.TimetableLookups.VersionRow;
import com.nemaz.school.timetable.application.TimetableModels.CopyVersionRequest;
import com.nemaz.school.timetable.application.TimetableModels.PublishRequest;
import com.nemaz.school.timetable.application.TimetableModels.VersionRequest;
import com.nemaz.school.timetable.application.TimetableModels.VersionStatus;
import com.nemaz.school.timetable.application.TimetableModels.VersionView;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Timetable versions (Database_Design §4.30, D29): a DRAFT is built, copied from any version, renamed or deleted; publishing makes
 * it immutable. Callers authorize ({@code school.timetable.manage}). Publishing rules:
 * <ul>
 * <li>the version has at least one lesson, and its bell schedule is the one it was created with;</li>
 * <li>{@code effectiveFrom} is a date in the school's (campus's) zone: not before today, inside the academic year, and later than
 * the effective date of the version it replaces; the new version applies until the end of the academic year;</li>
 * <li>at most one PUBLISHED version per school, academic year and campus: the previous one becomes SUPERSEDED and ends the day
 * before {@code effectiveFrom}. School-wide and campus versions of one year do not mix (409
 * {@code timetable.campus_scope_conflict});</li>
 * <li>publishing is audited ({@code timetable.publish}: ids, the date and the lesson count) and tells the teachers of the version
 * through {@link TimetablePublished}.</li>
 * </ul>
 */
@Service
@Transactional
public class VersionService {

	private static final String SELECT = """
			select v.id, v.campus_id, v.academic_year_id, v.academic_period_id, v.bell_schedule_id, v.version_no, v.name, v.status,
			       v.effective_from, v.effective_to, v.published_by, v.published_at,
			       (select count(*) from timetable_entries e where e.timetable_version_id = v.id) as entries
			from timetable_versions v""";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	private final TimetableAccess access;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	VersionService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups, TimetableAccess access, ApplicationEventPublisher events,
			Clock clock) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
		this.access = access;
		this.events = events;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<VersionView> list(UUID schoolId, VersionStatus status, UUID academicYearId) {
		return this.jdbc.sql(SELECT + " " + """
				where v.school_id = :school and (cast(:status as text) is null or v.status = cast(:status as text))
				   and (cast(:year as uuid) is null or v.academic_year_id = cast(:year as uuid))
				 order by v.academic_year_id, v.version_no desc""")
			.param("school", schoolId)
			.param("status", (status != null) ? status.name() : null)
			.param("year", academicYearId)
			.query(VersionService::view)
			.list();
	}

	@Transactional(readOnly = true)
	public VersionView get(UUID schoolId, UUID versionId) {
		return this.jdbc.sql(SELECT + " where v.id = :id and v.school_id = :school")
			.param("id", versionId)
			.param("school", schoolId)
			.query(VersionService::view)
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.version_not_found"));
	}

	public VersionView create(UUID schoolId, VersionRequest r) {
		this.lookups.requireCampus(schoolId, r.campusId());
		this.lookups.requireYear(schoolId, r.academicYearId());
		if (r.academicPeriodId() != null) {
			boolean ok = this.jdbc.sql("select exists (select 1 from academic_periods where id = :p and school_id = :s and academic_year_id = :y)")
				.param("p", r.academicPeriodId())
				.param("s", schoolId)
				.param("y", r.academicYearId())
				.query(Boolean.class)
				.single();
			if (!ok) {
				throw ApiException.badRequest("timetable.academic_period_invalid");
			}
		}
		UUID scheduleCampus = this.jdbc.sql("select campus_id from bell_schedules where id = :id and school_id = :s and status = 'ACTIVE'")
			.param("id", r.bellScheduleId())
			.param("s", schoolId)
			.query((rs, i) -> new UUID[] { Rows.uuid(rs, "campus_id") })
			.optional()
			.orElseThrow(() -> ApiException.badRequest("timetable.bell_schedule_invalid"))[0];
		if (scheduleCampus != null && r.campusId() != null && !scheduleCampus.equals(r.campusId())) {
			throw ApiException.badRequest("timetable.bell_schedule_invalid");
		}
		UUID id = insertDraft(schoolId, r.campusId(), r.academicYearId(), r.academicPeriodId(), r.bellScheduleId(), r.name().trim());
		this.audit.record(AuditEntry.of("timetable.version.create", AuditOutcome.SUCCESS).target("timetable_version", id).school(schoolId));
		return get(schoolId, id);
	}

	public VersionView rename(UUID schoolId, UUID versionId, String name) {
		this.lookups.draft(schoolId, versionId);
		this.jdbc.sql("update timetable_versions set name = :name, updated_at = now(), version = version + 1 where id = :id")
			.param("name", name.trim())
			.param("id", versionId)
			.update();
		this.audit.record(AuditEntry.of("timetable.version.rename", AuditOutcome.SUCCESS).target("timetable_version", versionId).school(schoolId));
		return get(schoolId, versionId);
	}

	/** Deletes a DRAFT with its lessons; a published version is never deleted. */
	public void delete(UUID schoolId, UUID versionId) {
		this.lookups.draft(schoolId, versionId);
		int lessons = this.jdbc.sql("select count(*) from timetable_entries where timetable_version_id = :id")
			.param("id", versionId)
			.query(Integer.class)
			.single();
		this.jdbc.sql("delete from timetable_versions where id = :id").param("id", versionId).update();
		this.audit.record(AuditEntry.of("timetable.version.delete", AuditOutcome.SUCCESS)
			.target("timetable_version", versionId)
			.school(schoolId)
			.metadata("lessons", lessons));
	}

	/** A new DRAFT with the same lessons (and teachers) as any version of the school: the way to change a published timetable. */
	public VersionView copy(UUID schoolId, UUID sourceId, CopyVersionRequest r) {
		VersionRow source = this.lookups.version(schoolId, sourceId, false);
		String name = (r != null && r.name() != null && !r.name().isBlank()) ? r.name().trim()
				: ((source.name().length() > 92) ? source.name().substring(0, 92) : source.name()) + " (copy)";
		UUID academicPeriod = this.jdbc.sql("select academic_period_id from timetable_versions where id = :id")
			.param("id", sourceId)
			.query((rs, i) -> new UUID[] { Rows.uuid(rs, "academic_period_id") })
			.single()[0];
		UUID id = insertDraft(schoolId, source.campusId(), source.academicYearId(), academicPeriod, source.bellScheduleId(), name);
		List<UUID[]> entries = this.jdbc.sql("select id from timetable_entries where timetable_version_id = :id order by id")
			.param("id", sourceId)
			.query((rs, i) -> new UUID[] { Rows.uuid(rs, "id"), Ids.newId() })
			.list();
		for (UUID[] pair : entries) {
			this.jdbc.sql("""
					insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, room_id, weekday, period_id, is_pinned)
					select :new, :version, school_id, class_id, subject_id, room_id, weekday, period_id, is_pinned from timetable_entries where id = :old""")
				.param("new", pair[1])
				.param("version", id)
				.param("old", pair[0])
				.update();
			this.jdbc.sql("""
					insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
					select :new, school_id, :version, teacher_id, weekday, period_id, role from timetable_entry_teachers where entry_id = :old""")
				.param("new", pair[1])
				.param("version", id)
				.param("old", pair[0])
				.update();
		}
		this.audit.record(AuditEntry.of("timetable.version.copy", AuditOutcome.SUCCESS)
			.target("timetable_version", id)
			.school(schoolId)
			.metadata("sourceId", sourceId.toString())
			.metadata("lessons", entries.size()));
		return get(schoolId, id);
	}

	public VersionView publish(UUID schoolId, UUID versionId, PublishRequest r) {
		VersionRow draft = this.lookups.draft(schoolId, versionId);
		// one publish at a time per school and year: the previous version is found and replaced under this lock
		AdvisoryLocks.acquire(this.jdbc, "timetable.publish:" + schoolId + ":" + draft.academicYearId());
		int lessons = this.jdbc.sql("select count(*) from timetable_entries where timetable_version_id = :id")
			.param("id", versionId)
			.query(Integer.class)
			.single();
		if (lessons == 0) {
			throw ApiException.conflict("timetable.version_empty");
		}
		ZoneId zone = this.access.zone(schoolId, draft.campusId());
		LocalDate from = r.effectiveFrom();
		if (from.isBefore(this.access.today(zone))) {
			throw ApiException.conflict("timetable.effective_in_past");
		}
		LocalDate[] year = this.jdbc.sql("select starts_on, ends_on from academic_years where id = :id")
			.param("id", draft.academicYearId())
			.query((rs, i) -> new LocalDate[] { Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on") })
			.single();
		if (from.isBefore(year[0]) || from.isAfter(year[1])) {
			throw ApiException.conflict("timetable.effective_outside_year");
		}
		boolean mixes = this.jdbc.sql("""
				select exists (select 1 from timetable_versions where school_id = :school and academic_year_id = :year and status = 'PUBLISHED'
				  and (campus_id is null) <> (cast(:campus as uuid) is null))""")
			.param("school", schoolId)
			.param("year", draft.academicYearId())
			.param("campus", draft.campusId())
			.query(Boolean.class)
			.single();
		if (mixes) {
			throw ApiException.conflict("timetable.campus_scope_conflict");
		}
		List<VersionRow> previous = new ArrayList<>();
		this.jdbc.sql("""
				select id from timetable_versions where school_id = :school and academic_year_id = :year and status = 'PUBLISHED'
				  and campus_id is not distinct from :campus for update""")
			.param("school", schoolId)
			.param("year", draft.academicYearId())
			.param("campus", draft.campusId())
			.query(UUID.class)
			.list()
			.forEach((id) -> previous.add(this.lookups.version(schoolId, id, false)));
		for (VersionRow old : previous) {
			if (!from.isAfter(old.effectiveFrom())) {
				throw ApiException.conflict("timetable.effective_date_conflict").with("previousEffectiveFrom", old.effectiveFrom().toString());
			}
		}
		for (VersionRow old : previous) {
			this.jdbc.sql("update timetable_versions set status = 'SUPERSEDED', effective_to = :to, updated_at = now(), version = version + 1 where id = :id")
				.param("to", from.minusDays(1))
				.param("id", old.id())
				.update();
		}
		try {
			this.jdbc.sql("""
					update timetable_versions set status = 'PUBLISHED', effective_from = :from, effective_to = :to, published_by = :by,
					       published_at = :at, updated_at = now(), version = version + 1 where id = :id""")
				.param("from", from)
				.param("to", year[1])
				.param("by", CurrentUser.currentId())
				.param("at", java.sql.Timestamp.from(this.clock.instant()))
				.param("id", versionId)
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (Constraints.violated(ex, "ux_timetable_one_published")) {
				throw ApiException.conflict("timetable.effective_date_conflict");
			}
			throw ex;
		}
		AuditEntry entry = AuditEntry.of("timetable.publish", AuditOutcome.SUCCESS)
			.target("timetable_version", versionId)
			.school(schoolId)
			.metadata("effectiveFrom", from.toString())
			.metadata("lessons", lessons);
		if (!previous.isEmpty()) {
			entry.metadata("supersededId", previous.getFirst().id().toString());
		}
		this.audit.record(entry);
		this.events.publishEvent(new TimetablePublished(versionId, schoolId));
		return get(schoolId, versionId);
	}

	// --- helpers --------------------------------------------------------------------------------

	private UUID insertDraft(UUID schoolId, UUID campusId, UUID yearId, UUID periodId, UUID scheduleId, String name) {
		AdvisoryLocks.acquire(this.jdbc, "timetable.version:" + schoolId + ":" + yearId);
		int next = this.jdbc.sql("select coalesce(max(version_no), 0) + 1 from timetable_versions where school_id = :s and academic_year_id = :y")
			.param("s", schoolId)
			.param("y", yearId)
			.query(Integer.class)
			.single();
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into timetable_versions (id, school_id, campus_id, academic_year_id, academic_period_id, bell_schedule_id, version_no, name)
				values (:id, :school, :campus, :year, :period, :schedule, :no, :name)""")
			.param("id", id)
			.param("school", schoolId)
			.param("campus", campusId)
			.param("year", yearId)
			.param("period", periodId)
			.param("schedule", scheduleId)
			.param("no", next)
			.param("name", name)
			.update();
		return id;
	}

	private static VersionView view(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new VersionView(Rows.uuid(rs, "id"), Rows.uuid(rs, "campus_id"), Rows.uuid(rs, "academic_year_id"),
				Rows.uuid(rs, "academic_period_id"), Rows.uuid(rs, "bell_schedule_id"), rs.getInt("version_no"), rs.getString("name"),
				VersionStatus.valueOf(rs.getString("status")), Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"),
				Rows.uuid(rs, "published_by"), Rows.instant(rs, "published_at"), rs.getInt("entries"));
	}

}
