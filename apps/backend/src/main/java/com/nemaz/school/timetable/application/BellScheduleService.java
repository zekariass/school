package com.nemaz.school.timetable.application;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableModels.BellPeriodRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellPeriodUpdateRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellPeriodView;
import com.nemaz.school.timetable.application.TimetableModels.BellScheduleRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellScheduleUpdateRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellScheduleView;
import com.nemaz.school.timetable.application.TimetableModels.PeriodKind;
import com.nemaz.school.timetable.application.TimetableModels.ScheduleStatus;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bell schedules and their periods (Database_Design §4.30). Callers authorize ({@code school.timetable.manage} to write, members
 * read). Rules: periods of one schedule never overlap and have unique numbers; a schedule has at most one default per campus (or
 * for the whole school); the periods of a schedule that a published (or superseded) version uses are frozen (409
 * {@code timetable.bell_schedule_in_use}, also a database trigger); a period that a lesson uses cannot be deleted.
 */
@Service
@Transactional
public class BellScheduleService {

	private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final JsonMapper json;

	private final TimetableLookups lookups;

	BellScheduleService(JdbcClient jdbc, AuditLog audit, JsonMapper json, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.json = json;
		this.lookups = lookups;
	}

	@Transactional(readOnly = true)
	public List<BellScheduleView> list(UUID schoolId) {
		return load(schoolId, null);
	}

	@Transactional(readOnly = true)
	public BellScheduleView get(UUID schoolId, UUID scheduleId) {
		return load(schoolId, scheduleId).stream().findFirst().orElseThrow(() -> ApiException.notFound("timetable.bell_schedule_not_found"));
	}

	public BellScheduleView create(UUID schoolId, BellScheduleRequest r) {
		this.lookups.requireCampus(schoolId, r.campusId());
		this.lookups.requireYear(schoolId, r.academicYearId());
		List<BellPeriodRequest> periods = (r.periods() != null) ? r.periods() : List.of();
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into bell_schedules (id, school_id, campus_id, academic_year_id, name) values (:id, :school, :campus, :year, :name)""")
			.param("id", id)
			.param("school", schoolId)
			.param("campus", r.campusId())
			.param("year", r.academicYearId())
			.param("name", r.name().trim())
			.update();
		List<Slot> slots = new ArrayList<>();
		for (BellPeriodRequest p : periods) {
			Slot slot = new Slot(p.periodNo(), p.startsAt(), p.endsAt());
			requireOrdered(slot);
			requireNoOverlap(slots, slot);
			slots.add(slot);
			insertPeriod(schoolId, id, p);
		}
		if (Boolean.TRUE.equals(r.makeDefault())) {
			makeDefault(schoolId, id, r.campusId());
		}
		this.audit.record(AuditEntry.of("timetable.bell_schedule.create", AuditOutcome.SUCCESS)
			.target("bell_schedule", id)
			.school(schoolId)
			.metadata("periods", periods.size()));
		return get(schoolId, id);
	}

	public BellScheduleView update(UUID schoolId, UUID scheduleId, BellScheduleUpdateRequest r) {
		Schedule schedule = lock(schoolId, scheduleId);
		String name = (r.name() != null && !r.name().isBlank()) ? r.name().trim() : schedule.name();
		ScheduleStatus status = (r.status() != null) ? r.status() : schedule.status();
		boolean wantsDefault = (r.makeDefault() != null) ? r.makeDefault() : schedule.isDefault();
		if (status == ScheduleStatus.ARCHIVED) {
			wantsDefault = false;
		}
		this.jdbc.sql("""
				update bell_schedules set name = :name, status = :status, is_default = false, updated_at = now(), version = version + 1
				where id = :id""")
			.param("name", name)
			.param("status", status.name())
			.param("id", scheduleId)
			.update();
		if (wantsDefault) {
			makeDefault(schoolId, scheduleId, schedule.campusId());
		}
		this.audit.record(AuditEntry.of("timetable.bell_schedule.update", AuditOutcome.SUCCESS)
			.target("bell_schedule", scheduleId)
			.school(schoolId)
			.metadata("status", status.name())
			.metadata("default", wantsDefault));
		return get(schoolId, scheduleId);
	}

	public BellScheduleView addPeriod(UUID schoolId, UUID scheduleId, BellPeriodRequest r) {
		lock(schoolId, scheduleId);
		requireNotFrozen(scheduleId);
		Slot slot = new Slot(r.periodNo(), r.startsAt(), r.endsAt());
		requireOrdered(slot);
		requireNoOverlap(slots(scheduleId, null), slot);
		UUID id = insertPeriod(schoolId, scheduleId, r);
		this.audit.record(AuditEntry.of("timetable.bell_period.create", AuditOutcome.SUCCESS)
			.target("bell_period", id)
			.school(schoolId)
			.metadata("scheduleId", scheduleId.toString()));
		return get(schoolId, scheduleId);
	}

	public BellScheduleView updatePeriod(UUID schoolId, UUID scheduleId, UUID periodId, BellPeriodUpdateRequest r) {
		lock(schoolId, scheduleId);
		requireNotFrozen(scheduleId);
		BellPeriodView before = loadPeriod(scheduleId, periodId);
		int no = (r.periodNo() != null) ? r.periodNo() : before.periodNo();
		PeriodKind kind = (r.kind() != null) ? r.kind() : before.kind();
		LocalTime from = (r.startsAt() != null) ? r.startsAt() : before.startsAt();
		LocalTime to = (r.endsAt() != null) ? r.endsAt() : before.endsAt();
		Map<String, String> labels = (r.labels() != null) ? r.labels() : before.labels();
		Slot slot = new Slot(no, from, to);
		requireOrdered(slot);
		requireNoOverlap(slots(scheduleId, periodId), slot);
		try {
			this.jdbc.sql("""
					update bell_periods set period_no = :no, kind = :kind, starts_at = :from, ends_at = :to,
					       label_i18n = cast(:labels as jsonb), updated_at = now(), version = version + 1
					where id = :id""")
				.param("no", no)
				.param("kind", kind.name())
				.param("from", from)
				.param("to", to)
				.param("labels", this.json.writeValueAsString(labels))
				.param("id", periodId)
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw periodConflict(ex);
		}
		this.audit.record(AuditEntry.of("timetable.bell_period.update", AuditOutcome.SUCCESS)
			.target("bell_period", periodId)
			.school(schoolId)
			.metadata("scheduleId", scheduleId.toString()));
		return get(schoolId, scheduleId);
	}

	public void deletePeriod(UUID schoolId, UUID scheduleId, UUID periodId) {
		lock(schoolId, scheduleId);
		requireNotFrozen(scheduleId);
		loadPeriod(scheduleId, periodId);
		try {
			this.jdbc.sql("delete from bell_periods where id = :id").param("id", periodId).update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("timetable.period_in_use");
		}
		this.audit.record(AuditEntry.of("timetable.bell_period.delete", AuditOutcome.SUCCESS)
			.target("bell_period", periodId)
			.school(schoolId)
			.metadata("scheduleId", scheduleId.toString()));
	}

	// --- rules ----------------------------------------------------------------------------------

	private record Slot(int no, LocalTime from, LocalTime to) {
	}

	private record Schedule(String name, UUID campusId, ScheduleStatus status, boolean isDefault) {
	}

	private static void requireOrdered(Slot slot) {
		if (!slot.to().isAfter(slot.from())) {
			throw ApiException.badRequest("timetable.period_times_invalid");
		}
	}

	private static void requireNoOverlap(List<Slot> others, Slot slot) {
		for (Slot other : others) {
			if (other.no() == slot.no()) {
				throw ApiException.conflict("timetable.period_no_taken");
			}
			if (slot.from().isBefore(other.to()) && other.from().isBefore(slot.to())) {
				throw ApiException.conflict("timetable.period_overlap");
			}
		}
	}

	private static ApiException periodConflict(DataIntegrityViolationException ex) {
		if (Constraints.violated(ex, "ux_bell_period_no")) {
			return ApiException.conflict("timetable.period_no_taken");
		}
		if (Constraints.violated(ex, "timetable_bell_schedule_in_use")) {
			return ApiException.conflict("timetable.bell_schedule_in_use");
		}
		throw ex;
	}

	private List<Slot> slots(UUID scheduleId, UUID except) {
		return this.jdbc.sql("select id, period_no, starts_at, ends_at from bell_periods where bell_schedule_id = :s order by period_no")
			.param("s", scheduleId)
			.query((rs, i) -> new Object[] { Rows.uuid(rs, "id"), new Slot(rs.getInt("period_no"), rs.getObject("starts_at", LocalTime.class),
					rs.getObject("ends_at", LocalTime.class)) })
			.list()
			.stream()
			.filter((row) -> !row[0].equals(except))
			.map((row) -> (Slot) row[1])
			.toList();
	}

	private void requireNotFrozen(UUID scheduleId) {
		if (frozen(scheduleId)) {
			throw ApiException.conflict("timetable.bell_schedule_in_use");
		}
	}

	private boolean frozen(UUID scheduleId) {
		return this.jdbc.sql("select exists (select 1 from timetable_versions where bell_schedule_id = :s and status <> 'DRAFT')")
			.param("s", scheduleId)
			.query(Boolean.class)
			.single();
	}

	/** Makes the schedule the only default of its campus (or of the whole school when it has none). */
	private void makeDefault(UUID schoolId, UUID scheduleId, UUID campusId) {
		this.jdbc.sql("""
				update bell_schedules set is_default = false, updated_at = now(), version = version + 1
				where school_id = :school and id <> :id and is_default and campus_id is not distinct from :campus""")
			.param("school", schoolId)
			.param("id", scheduleId)
			.param("campus", campusId)
			.update();
		this.jdbc.sql("update bell_schedules set is_default = true, updated_at = now(), version = version + 1 where id = :id and status = 'ACTIVE'")
			.param("id", scheduleId)
			.update();
	}

	private UUID insertPeriod(UUID schoolId, UUID scheduleId, BellPeriodRequest p) {
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into bell_periods (id, bell_schedule_id, school_id, period_no, label_i18n, kind, starts_at, ends_at)
					values (:id, :schedule, :school, :no, cast(:labels as jsonb), :kind, :from, :to)""")
				.param("id", id)
				.param("schedule", scheduleId)
				.param("school", schoolId)
				.param("no", p.periodNo())
				.param("labels", this.json.writeValueAsString((p.labels() != null) ? p.labels() : Map.of()))
				.param("kind", ((p.kind() != null) ? p.kind() : PeriodKind.LESSON).name())
				.param("from", p.startsAt())
				.param("to", p.endsAt())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw periodConflict(ex);
		}
		return id;
	}

	private Schedule lock(UUID schoolId, UUID scheduleId) {
		return this.jdbc.sql("select name, campus_id, status, is_default from bell_schedules where id = :id and school_id = :school for update")
			.param("id", scheduleId)
			.param("school", schoolId)
			.query((rs, i) -> new Schedule(rs.getString("name"), Rows.uuid(rs, "campus_id"), ScheduleStatus.valueOf(rs.getString("status")),
					rs.getBoolean("is_default")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.bell_schedule_not_found"));
	}

	// --- reads ------------------------------------------------------------------------------------

	private BellPeriodView loadPeriod(UUID scheduleId, UUID periodId) {
		return this.jdbc.sql("""
				select id, period_no, kind, starts_at, ends_at, label_i18n::text as labels from bell_periods
				where id = :id and bell_schedule_id = :schedule""")
			.param("id", periodId)
			.param("schedule", scheduleId)
			.query(this::period)
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.period_not_found"));
	}

	private BellPeriodView period(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new BellPeriodView(Rows.uuid(rs, "id"), rs.getInt("period_no"), PeriodKind.valueOf(rs.getString("kind")),
				rs.getObject("starts_at", LocalTime.class), rs.getObject("ends_at", LocalTime.class),
				this.json.readValue(rs.getString("labels"), LABELS));
	}

	private List<BellScheduleView> load(UUID schoolId, UUID only) {
		Map<UUID, List<BellPeriodView>> periods = new LinkedHashMap<>();
		this.jdbc.sql("""
				select p.bell_schedule_id, p.id, p.period_no, p.kind, p.starts_at, p.ends_at, p.label_i18n::text as labels
				from bell_periods p where p.school_id = :school and (cast(:only as uuid) is null or p.bell_schedule_id = cast(:only as uuid))
				order by p.bell_schedule_id, p.period_no""")
			.param("school", schoolId)
			.param("only", only)
			.query((rs) -> {
				periods.computeIfAbsent(Rows.uuid(rs, "bell_schedule_id"), (k) -> new ArrayList<>()).add(period(rs, 0));
			});
		return this.jdbc.sql("""
				select s.id, s.campus_id, s.academic_year_id, s.name, s.is_default, s.status,
				       exists (select 1 from timetable_versions v where v.bell_schedule_id = s.id and v.status <> 'DRAFT') as frozen
				from bell_schedules s where s.school_id = :school and (cast(:only as uuid) is null or s.id = cast(:only as uuid))
				order by s.status, s.name, s.id""")
			.param("school", schoolId)
			.param("only", only)
			.query((rs, i) -> new BellScheduleView(Rows.uuid(rs, "id"), Rows.uuid(rs, "campus_id"), Rows.uuid(rs, "academic_year_id"),
					rs.getString("name"), rs.getBoolean("is_default"), ScheduleStatus.valueOf(rs.getString("status")), rs.getBoolean("frozen"),
					periods.getOrDefault(Rows.uuid(rs, "id"), List.of())))
			.list();
	}

}
