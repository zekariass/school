package com.nemaz.school.timetable.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Constraints;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableLookups.VersionRow;
import com.nemaz.school.timetable.application.TimetableModels.Clash;
import com.nemaz.school.timetable.application.TimetableModels.ClashKind;
import com.nemaz.school.timetable.application.TimetableModels.EntryCheckRequest;
import com.nemaz.school.timetable.application.TimetableModels.EntryCheckView;
import com.nemaz.school.timetable.application.TimetableModels.EntryRequest;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherRequest;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherRole;
import com.nemaz.school.timetable.application.TimetableModels.EntryTeacherView;
import com.nemaz.school.timetable.application.TimetableModels.EntryView;
import com.nemaz.school.timetable.application.TimetableModels.UnavailableTeacher;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lessons of a DRAFT version (Database_Design §4.30, D29, D40). Callers authorize ({@code school.timetable.manage}).
 *
 * <p>
 * <b>Clash detection mirrors the database.</b> Within one version a class, a teacher and a room are each in one place per
 * weekday and period: the unique indexes {@code ux_timetable_entry_class_slot}, {@code ux_timetable_entry_teacher_slot} and
 * {@code ux_timetable_entry_room_slot} (a lesson without a room never clashes on rooms). {@link #check} answers the same
 * question the indexes ask, so the builder can show the reason before a drop; a write runs the same check and answers 409
 * {@code timetable.clash_class}, {@code timetable.clash_teacher} or {@code timetable.clash_room} with the clashes in the
 * problem's {@code clashes} member; when two writers still race past the check, the index refuses the second and the same codes
 * are answered (without the list). Writers of one version are serialized by the version's row lock.
 *
 * <p>
 * Other rules: the class is ACTIVE, belongs to the version's academic year (and to its campus when the version has one), and the
 * subject is one of the class's subjects; the period is a LESSON period of the version's bell schedule; the room is active (and
 * on the version's campus when both name one); every teacher is an ACTIVE teacher of the school, at most one is the LEAD (the
 * first is the LEAD when no role is given), at most four. A version that is not a DRAFT is 409
 * {@code timetable.version_not_draft}.
 */
@Service
@Transactional
public class EntryService {

	private static final int MAX_TEACHERS = 4;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final TimetableLookups lookups;

	EntryService(JdbcClient jdbc, AuditLog audit, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.lookups = lookups;
	}

	/** A lesson as the rules see it. */
	private record Candidate(UUID classId, UUID subjectId, UUID roomId, int weekday, UUID periodId, List<Teacher> teachers) {
	}

	private record Teacher(UUID id, EntryTeacherRole role) {
	}

	// --- reads ----------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<EntryView> list(UUID schoolId, UUID versionId, UUID classId, UUID teacherId, UUID roomId, Integer weekday) {
		this.lookups.version(schoolId, versionId, false);
		Map<UUID, List<EntryTeacherView>> teachers = teachers(versionId, null);
		return this.jdbc.sql("""
				select e.id, e.timetable_version_id, e.class_id, e.subject_id, e.room_id, e.weekday, e.period_id, e.is_pinned
				from timetable_entries e join bell_periods p on p.id = e.period_id
				where e.timetable_version_id = :version
				  and (cast(:class as uuid) is null or e.class_id = cast(:class as uuid))
				  and (cast(:room as uuid) is null or e.room_id = cast(:room as uuid))
				  and (cast(:weekday as int) is null or e.weekday = cast(:weekday as int))
				  and (cast(:teacher as uuid) is null or exists (select 1 from timetable_entry_teachers t
				         where t.entry_id = e.id and t.teacher_id = cast(:teacher as uuid)))
				order by e.weekday, p.period_no, e.class_id, e.id""")
			.param("version", versionId)
			.param("class", classId)
			.param("room", roomId)
			.param("weekday", weekday)
			.param("teacher", teacherId)
			.query((rs, i) -> entry(rs, teachers))
			.list();
	}

	@Transactional(readOnly = true)
	public EntryView get(UUID schoolId, UUID versionId, UUID entryId) {
		this.lookups.version(schoolId, versionId, false);
		return load(versionId, entryId);
	}

	private EntryView load(UUID versionId, UUID entryId) {
		Map<UUID, List<EntryTeacherView>> teachers = teachers(versionId, entryId);
		return this.jdbc.sql("""
				select id, timetable_version_id, class_id, subject_id, room_id, weekday, period_id, is_pinned from timetable_entries
				where id = :id and timetable_version_id = :version""")
			.param("id", entryId)
			.param("version", versionId)
			.query((rs, i) -> entry(rs, teachers))
			.optional()
			.orElseThrow(() -> ApiException.notFound("timetable.entry_not_found"));
	}

	private Map<UUID, List<EntryTeacherView>> teachers(UUID versionId, UUID entryId) {
		Map<UUID, List<EntryTeacherView>> out = new LinkedHashMap<>();
		this.jdbc.sql("""
				select t.entry_id, t.teacher_id, u.display_name, t.role from timetable_entry_teachers t join users u on u.id = t.teacher_id
				where t.timetable_version_id = :version and (cast(:entry as uuid) is null or t.entry_id = cast(:entry as uuid))
				order by t.entry_id, t.role desc, u.display_name, t.teacher_id""")
			.param("version", versionId)
			.param("entry", entryId)
			.query((rs) -> {
				out.computeIfAbsent(Rows.uuid(rs, "entry_id"), (k) -> new ArrayList<>())
					.add(new EntryTeacherView(Rows.uuid(rs, "teacher_id"), rs.getString("display_name"),
							EntryTeacherRole.valueOf(rs.getString("role"))));
			});
		return out;
	}

	private static EntryView entry(java.sql.ResultSet rs, Map<UUID, List<EntryTeacherView>> teachers) throws java.sql.SQLException {
		UUID id = Rows.uuid(rs, "id");
		return new EntryView(id, Rows.uuid(rs, "timetable_version_id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "room_id"), rs.getInt("weekday"), Rows.uuid(rs, "period_id"), teachers.getOrDefault(id, List.of()),
				rs.getBoolean("is_pinned"));
	}

	// --- writes ---------------------------------------------------------------------------------

	public EntryView create(UUID schoolId, UUID versionId, EntryRequest r) {
		VersionRow version = this.lookups.draft(schoolId, versionId);
		Candidate c = candidate(r.classId(), r.subjectId(), r.roomId(), r.weekday(), r.periodId(), r.teachers());
		validate(version, c);
		requireNoClash(versionId, c, null);
		requireAvailable(schoolId, c, null, r.acknowledgeUnavailable());
		UUID id = Ids.newId();
		try {
			insert(schoolId, versionId, id, c);
		}
		catch (DataIntegrityViolationException ex) {
			throw clashFrom(ex);
		}
		this.audit.record(AuditEntry.of("timetable.entry.create", AuditOutcome.SUCCESS)
			.target("timetable_entry", id)
			.school(schoolId)
			.metadata("versionId", versionId.toString()));
		return load(versionId, id);
	}

	/** Replaces a lesson (this is how a lesson is moved, given another room or other teachers). */
	public EntryView replace(UUID schoolId, UUID versionId, UUID entryId, EntryRequest r) {
		VersionRow version = this.lookups.draft(schoolId, versionId);
		load(versionId, entryId);
		Candidate c = candidate(r.classId(), r.subjectId(), r.roomId(), r.weekday(), r.periodId(), r.teachers());
		validate(version, c);
		requireNoClash(versionId, c, entryId);
		requireAvailable(schoolId, c, entryId, r.acknowledgeUnavailable());
		try {
			// the old teachers go first: moving the lesson would otherwise carry them to the new slot, where they may be busy
			this.jdbc.sql("delete from timetable_entry_teachers where entry_id = :id").param("id", entryId).update();
			this.jdbc.sql("""
					update timetable_entries set class_id = :class, subject_id = :subject, room_id = :room, weekday = :weekday, period_id = :period,
					       updated_at = now(), version = version + 1 where id = :id""")
				.param("class", c.classId())
				.param("subject", c.subjectId())
				.param("room", c.roomId())
				.param("weekday", c.weekday())
				.param("period", c.periodId())
				.param("id", entryId)
				.update();
			insertTeachers(schoolId, versionId, entryId, c);
		}
		catch (DataIntegrityViolationException ex) {
			throw clashFrom(ex);
		}
		this.audit.record(AuditEntry.of("timetable.entry.update", AuditOutcome.SUCCESS)
			.target("timetable_entry", entryId)
			.school(schoolId)
			.metadata("versionId", versionId.toString()));
		return load(versionId, entryId);
	}

	/** Locks or unlocks a lesson of a DRAFT: the generator (M38) keeps a locked lesson where it is. */
	public EntryView setLocked(UUID schoolId, UUID versionId, UUID entryId, boolean locked) {
		this.lookups.draft(schoolId, versionId);
		load(versionId, entryId);
		this.jdbc.sql("update timetable_entries set is_pinned = :locked, updated_at = now(), version = version + 1 where id = :id")
			.param("locked", locked)
			.param("id", entryId)
			.update();
		this.audit.record(AuditEntry.of(locked ? "timetable.entry.lock" : "timetable.entry.unlock", AuditOutcome.SUCCESS)
			.target("timetable_entry", entryId)
			.school(schoolId)
			.metadata("versionId", versionId.toString()));
		return load(versionId, entryId);
	}

	public void delete(UUID schoolId, UUID versionId, UUID entryId) {
		this.lookups.draft(schoolId, versionId);
		load(versionId, entryId);
		this.jdbc.sql("delete from timetable_entries where id = :id").param("id", entryId).update();
		this.audit.record(AuditEntry.of("timetable.entry.delete", AuditOutcome.SUCCESS)
			.target("timetable_entry", entryId)
			.school(schoolId)
			.metadata("versionId", versionId.toString()));
	}

	/** The question the unique indexes ask, answered without writing: what would this lesson collide with? */
	@Transactional(readOnly = true)
	public EntryCheckView check(UUID schoolId, UUID versionId, EntryCheckRequest r) {
		VersionRow version = this.lookups.version(schoolId, versionId, false);
		if (version.status() != TimetableModels.VersionStatus.DRAFT) {
			throw ApiException.conflict("timetable.version_not_draft");
		}
		Candidate c = candidate(r.classId(), r.subjectId(), r.roomId(), r.weekday(), r.periodId(), r.teachers());
		validate(version, c);
		List<Clash> clashes = clashes(versionId, c, r.entryId());
		return new EntryCheckView(clashes.isEmpty(), clashes, unavailable(schoolId, c, r.entryId()));
	}

	// --- rules ----------------------------------------------------------------------------------

	private static Candidate candidate(UUID classId, UUID subjectId, UUID roomId, Integer weekday, UUID periodId,
			List<EntryTeacherRequest> requested) {
		List<EntryTeacherRequest> given = (requested != null) ? requested : List.of();
		if (given.size() > MAX_TEACHERS) {
			throw ApiException.badRequest("timetable.teachers_invalid");
		}
		Set<UUID> seen = new LinkedHashSet<>();
		// the first teacher without a role leads, unless somebody is named LEAD
		boolean leadTaken = given.stream().anyMatch((t) -> t.role() == EntryTeacherRole.LEAD);
		List<Teacher> teachers = new ArrayList<>();
		for (EntryTeacherRequest t : given) {
			if (!seen.add(t.teacherId())) {
				throw ApiException.badRequest("timetable.teachers_invalid");
			}
			EntryTeacherRole role = t.role();
			if (role == null) {
				role = leadTaken ? EntryTeacherRole.CO : EntryTeacherRole.LEAD;
				leadTaken = true;
			}
			teachers.add(new Teacher(t.teacherId(), role));
		}
		if (teachers.stream().filter((t) -> t.role() == EntryTeacherRole.LEAD).count() > 1) {
			throw ApiException.badRequest("timetable.teachers_invalid");
		}
		return new Candidate(classId, subjectId, roomId, weekday, periodId, teachers);
	}

	private void validate(VersionRow version, Candidate c) {
		UUID school = version.schoolId();
		boolean classOk = this.jdbc.sql("""
				select exists (select 1 from classes where id = :c and school_id = :s and status = 'ACTIVE'
				  and academic_year_id = :year and (cast(:campus as uuid) is null or campus_id = cast(:campus as uuid)))""")
			.param("c", c.classId())
			.param("s", school)
			.param("year", version.academicYearId())
			.param("campus", version.campusId())
			.query(Boolean.class)
			.single();
		if (!classOk) {
			throw ApiException.badRequest("timetable.class_invalid");
		}
		boolean subjectOk = this.jdbc.sql("""
				select exists (select 1 from class_subjects cs join subjects s on s.id = cs.subject_id
				  where cs.class_id = :c and cs.subject_id = :sub and cs.school_id = :s and s.is_active)""")
			.param("c", c.classId())
			.param("sub", c.subjectId())
			.param("s", school)
			.query(Boolean.class)
			.single();
		if (!subjectOk) {
			throw ApiException.badRequest("timetable.subject_invalid");
		}
		boolean periodOk = this.jdbc.sql("select exists (select 1 from bell_periods where id = :p and bell_schedule_id = :b and school_id = :s and kind = 'LESSON')")
			.param("p", c.periodId())
			.param("b", version.bellScheduleId())
			.param("s", school)
			.query(Boolean.class)
			.single();
		if (!periodOk) {
			throw ApiException.badRequest("timetable.period_invalid");
		}
		if (c.roomId() != null) {
			boolean roomOk = this.jdbc.sql("""
					select exists (select 1 from rooms where id = :r and school_id = :s and is_active
					  and (cast(:campus as uuid) is null or campus_id is null or campus_id = cast(:campus as uuid)))""")
				.param("r", c.roomId())
				.param("s", school)
				.param("campus", version.campusId())
				.query(Boolean.class)
				.single();
			if (!roomOk) {
				throw ApiException.badRequest("timetable.room_invalid");
			}
		}
		if (!this.lookups.allActiveTeachers(school, c.teachers().stream().map(Teacher::id).toList())) {
			throw ApiException.badRequest("timetable.teacher_invalid");
		}
	}

	private List<Clash> clashes(UUID versionId, Candidate c, UUID except) {
		List<Clash> out = new ArrayList<>();
		this.jdbc.sql("""
				select id from timetable_entries where timetable_version_id = :v and class_id = :c and weekday = :w and period_id = :p
				  and (cast(:x as uuid) is null or id <> cast(:x as uuid))""")
			.param("v", versionId)
			.param("c", c.classId())
			.param("w", c.weekday())
			.param("p", c.periodId())
			.param("x", except)
			.query(UUID.class)
			.list()
			.forEach((id) -> out.add(new Clash(ClashKind.CLASS, id, null)));
		if (!c.teachers().isEmpty()) {
			this.jdbc.sql("""
					select entry_id, teacher_id from timetable_entry_teachers where timetable_version_id = :v and weekday = :w and period_id = :p
					  and teacher_id in (:t) and (cast(:x as uuid) is null or entry_id <> cast(:x as uuid)) order by entry_id, teacher_id""")
				.param("v", versionId)
				.param("w", c.weekday())
				.param("p", c.periodId())
				.param("t", c.teachers().stream().map(Teacher::id).toList())
				.param("x", except)
				.query((rs) -> {
					out.add(new Clash(ClashKind.TEACHER, Rows.uuid(rs, "entry_id"), Rows.uuid(rs, "teacher_id")));
				});
		}
		if (c.roomId() != null) {
			this.jdbc.sql("""
					select id from timetable_entries where timetable_version_id = :v and room_id = :r and weekday = :w and period_id = :p
					  and (cast(:x as uuid) is null or id <> cast(:x as uuid))""")
				.param("v", versionId)
				.param("r", c.roomId())
				.param("w", c.weekday())
				.param("p", c.periodId())
				.param("x", except)
				.query(UUID.class)
				.list()
				.forEach((id) -> out.add(new Clash(ClashKind.ROOM, id, null)));
		}
		return out;
	}

	private void requireNoClash(UUID versionId, Candidate c, UUID except) {
		List<Clash> clashes = clashes(versionId, c, except);
		if (!clashes.isEmpty()) {
			throw ApiException.conflict(code(clashes.getFirst().kind())).with("clashes", clashes);
		}
	}

	/**
	 * The teachers of the lesson the school marked unavailable in its weekday and period ({@code teacher_unavailability}: the
	 * period number of the lesson's bell period, or the whole day). A teacher who already teaches the lesson being changed in the
	 * same weekday and period is not reported again, so editing a room or a subject of an acknowledged lesson stays quiet.
	 */
	private List<UnavailableTeacher> unavailable(UUID schoolId, Candidate c, UUID except) {
		if (c.teachers().isEmpty()) {
			return List.of();
		}
		return this.jdbc.sql("""
				select a.teacher_id, a.weekday, a.period_no
				from teacher_unavailability a join bell_periods p on p.id = :p
				where a.school_id = :s and a.teacher_id in (:t) and a.weekday = :w and (a.period_no is null or a.period_no = p.period_no)
				  and not exists (select 1 from timetable_entry_teachers et where et.entry_id = cast(:x as uuid)
				        and et.teacher_id = a.teacher_id and et.weekday = :w and et.period_id = :p)
				order by a.teacher_id, a.period_no nulls first""")
			.param("s", schoolId)
			.param("p", c.periodId())
			.param("w", c.weekday())
			.param("t", c.teachers().stream().map(Teacher::id).toList())
			.param("x", except)
			.query((rs, i) -> new UnavailableTeacher(Rows.uuid(rs, "teacher_id"), rs.getInt("weekday"), Rows.integer(rs, "period_no")))
			.list();
	}

	private void requireAvailable(UUID schoolId, Candidate c, UUID except, Boolean acknowledged) {
		if (Boolean.TRUE.equals(acknowledged)) {
			return;
		}
		List<UnavailableTeacher> unavailable = unavailable(schoolId, c, except);
		if (!unavailable.isEmpty()) {
			throw ApiException.conflict("timetable.teacher_unavailable").with("unavailable", unavailable);
		}
	}

	private static String code(ClashKind kind) {
		return switch (kind) {
			case CLASS -> "timetable.clash_class";
			case TEACHER -> "timetable.clash_teacher";
			case ROOM -> "timetable.clash_room";
		};
	}

	/** Two writers that raced past the check: the unique index refused the second. */
	private static RuntimeException clashFrom(DataIntegrityViolationException ex) {
		if (Constraints.violated(ex, "ux_timetable_entry_class_slot")) {
			return ApiException.conflict(code(ClashKind.CLASS));
		}
		if (Constraints.violated(ex, "ux_timetable_entry_teacher_slot")) {
			return ApiException.conflict(code(ClashKind.TEACHER));
		}
		if (Constraints.violated(ex, "ux_timetable_entry_room_slot")) {
			return ApiException.conflict(code(ClashKind.ROOM));
		}
		if (Constraints.violated(ex, "timetable_published_immutable")) {
			return ApiException.conflict("timetable.version_not_draft");
		}
		return ex;
	}

	private void insert(UUID schoolId, UUID versionId, UUID id, Candidate c) {
		this.jdbc.sql("""
				insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, room_id, weekday, period_id)
				values (:id, :version, :school, :class, :subject, :room, :weekday, :period)""")
			.param("id", id)
			.param("version", versionId)
			.param("school", schoolId)
			.param("class", c.classId())
			.param("subject", c.subjectId())
			.param("room", c.roomId())
			.param("weekday", c.weekday())
			.param("period", c.periodId())
			.update();
		insertTeachers(schoolId, versionId, id, c);
	}

	private void insertTeachers(UUID schoolId, UUID versionId, UUID entryId, Candidate c) {
		for (Teacher t : c.teachers()) {
			this.jdbc.sql("""
					insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
					values (:entry, :school, :version, :teacher, :weekday, :period, :role)""")
				.param("entry", entryId)
				.param("school", schoolId)
				.param("version", versionId)
				.param("teacher", t.id())
				.param("weekday", c.weekday())
				.param("period", c.periodId())
				.param("role", t.role().name())
				.update();
		}
	}

}
