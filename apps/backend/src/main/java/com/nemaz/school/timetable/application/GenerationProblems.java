package com.nemaz.school.timetable.application;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.GeneratorModels.ExistingLessons;
import com.nemaz.school.timetable.application.GenerationStore.StoredOptions;
import com.nemaz.school.timetable.application.TimetableLookups.VersionRow;
import com.nemaz.school.timetable.application.TimetableModels.RoomType;
import com.nemaz.school.timetable.application.TimetableModels.VersionStatus;
import com.nemaz.school.timetable.domain.TimetableSolver.BlockSpec;
import com.nemaz.school.timetable.domain.TimetableSolver.Placement;
import com.nemaz.school.timetable.domain.TimetableSolver.Problem;
import com.nemaz.school.timetable.domain.TimetableSolver.Unit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Between the school's data and the solver: reads a DRAFT version, the requirements, the bell schedule, the rooms and the
 * teachers' unavailable periods into a {@link Problem} (small integers), and writes the solver's placements back as lessons.
 *
 * <p>
 * What is read: the ACTIVE classes of the version's academic year (and campus) and their weekly requirements; the teacher of a
 * requirement, else the class's ACTIVE subject teacher ({@code class_teachers}), and only when that user is an ACTIVE teacher of the
 * school (otherwise the lessons are placed without a teacher and counted); the lessons kept in the draft (see
 * {@link ExistingLessons}); rooms that are active and fit the version's campus; teacher unavailability. Only the LESSON periods of
 * the bell schedule are slots; two periods may form a double lesson only when their numbers are consecutive.
 */
@Component
class GenerationProblems {

	/** A failure with a code that the job records (no_lesson_periods, no_requirements, draft_changed, version_not_draft, ...). */
	static final class GenerationFailure extends RuntimeException {

		private final String code;

		GenerationFailure(String code) {
			super(code);
			this.code = code;
		}

		String code() {
			return this.code;
		}

	}

	record UnitInfo(UUID classId, UUID subjectId) {
	}

	/** The problem and what is needed to turn its answer into lessons. */
	record Loaded(Problem problem, List<Integer> weekdays, List<UUID> periodIds, List<UUID> teacherIds, List<UUID> roomIds,
			List<UnitInfo> units, int requiredLessons, int keptLessons, int lessonsWithoutTeacher, int skippedRequirements,
			String fingerprint) {
	}

	private record Existing(UUID id, UUID classId, UUID subjectId, UUID roomId, int weekday, UUID periodId, boolean pinned) {
	}

	private record Requirement(UUID classId, UUID subjectId, UUID teacherId, int perWeek, int maxPerDay, boolean needsDouble, String roomType) {
	}

	private final JdbcClient jdbc;

	private final JdbcTemplate template;

	private final TimetableLookups lookups;

	GenerationProblems(JdbcClient jdbc, JdbcTemplate template, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.template = template;
		this.lookups = lookups;
	}

	// --- reading -------------------------------------------------------------------------------------

	Loaded load(UUID schoolId, UUID versionId, StoredOptions options) {
		VersionRow version = this.lookups.version(schoolId, versionId, false);
		if (version.status() != VersionStatus.DRAFT) {
			throw new GenerationFailure("version_not_draft");
		}
		String fingerprint = fingerprint(versionId);
		// the lesson periods of the bell schedule, in order; a double needs consecutive numbers
		List<UUID> periodIds = new ArrayList<>();
		List<Integer> periodNos = new ArrayList<>();
		this.jdbc.sql("select id, period_no from bell_periods where bell_schedule_id = :b and kind = 'LESSON' order by period_no")
			.param("b", version.bellScheduleId())
			.query((rs) -> {
				periodIds.add(Rows.uuid(rs, "id"));
				periodNos.add(rs.getInt("period_no"));
			});
		if (periodIds.isEmpty()) {
			throw new GenerationFailure("no_lesson_periods");
		}
		int periods = periodIds.size();
		boolean[] doubleOk = new boolean[periods];
		for (int p = 0; p + 1 < periods; p++) {
			doubleOk[p] = periodNos.get(p + 1) == periodNos.get(p) + 1;
		}
		Map<UUID, Integer> periodIndex = new HashMap<>();
		Map<Integer, Integer> periodNoIndex = new HashMap<>();
		for (int p = 0; p < periods; p++) {
			periodIndex.put(periodIds.get(p), p);
			periodNoIndex.put(periodNos.get(p), p);
		}
		List<Integer> weekdays = options.weekdays().stream().distinct().sorted().toList();
		Map<Integer, Integer> dayIndex = new HashMap<>();
		for (int d = 0; d < weekdays.size(); d++) {
			dayIndex.put(weekdays.get(d), d);
		}
		int days = weekdays.size();

		// lessons already in the draft, and which of them stay
		List<Existing> existing = this.jdbc.sql("""
				select id, class_id, subject_id, room_id, weekday, period_id, is_pinned from timetable_entries
				where timetable_version_id = :v order by id""")
			.param("v", versionId)
			.query((rs, i) -> new Existing(Rows.uuid(rs, "id"), Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"),
					Rows.uuid(rs, "room_id"), rs.getInt("weekday"), Rows.uuid(rs, "period_id"), rs.getBoolean("is_pinned")))
			.list();
		Map<UUID, List<UUID>> entryTeachers = new HashMap<>();
		this.jdbc.sql("select entry_id, teacher_id from timetable_entry_teachers where timetable_version_id = :v order by entry_id, teacher_id")
			.param("v", versionId)
			.query((rs) -> {
				entryTeachers.computeIfAbsent(Rows.uuid(rs, "entry_id"), (k) -> new ArrayList<>()).add(Rows.uuid(rs, "teacher_id"));
			});
		List<Existing> kept = existing.stream().filter((e) -> keeps(options.existing(), e)).toList();
		Map<String, Integer> keptPerUnit = new HashMap<>();
		for (Existing e : kept) {
			keptPerUnit.merge(e.classId() + ":" + e.subjectId(), 1, Integer::sum);
		}

		// classes, requirements and who teaches them
		Map<UUID, Integer> classSizes = new HashMap<>();
		this.jdbc.sql("""
				select c.id, (select count(*) from class_students cs where cs.class_id = c.id and cs.status = 'ACTIVE') as size
				from classes c where c.school_id = :s and c.status = 'ACTIVE' and c.academic_year_id = :year
				  and (cast(:campus as uuid) is null or c.campus_id = cast(:campus as uuid))""")
			.param("s", schoolId)
			.param("year", version.academicYearId())
			.param("campus", version.campusId())
			.query((rs) -> {
				classSizes.put(Rows.uuid(rs, "id"), rs.getInt("size"));
			});
		Set<String> classSubjects = new HashSet<>();
		this.jdbc.sql("""
				select cs.class_id, cs.subject_id from class_subjects cs join subjects s on s.id = cs.subject_id
				where cs.school_id = :s and s.is_active""")
			.param("s", schoolId)
			.query((rs) -> {
				classSubjects.add(Rows.uuid(rs, "class_id") + ":" + Rows.uuid(rs, "subject_id"));
			});
		Set<UUID> activeTeachers = new HashSet<>(this.jdbc.sql("""
				select user_id from school_staff where school_id = :s and staff_type = 'TEACHER' and status = 'ACTIVE'""")
			.param("s", schoolId)
			.query(UUID.class)
			.list());
		Map<String, UUID> subjectTeacher = new HashMap<>();
		this.jdbc.sql("""
				select class_id, subject_id, teacher_id from class_teachers
				where school_id = :s and status = 'ACTIVE' and role = 'SUBJECT_TEACHER' and subject_id is not null
				order by joined_at, id""")
			.param("s", schoolId)
			.query((rs) -> {
				subjectTeacher.putIfAbsent(Rows.uuid(rs, "class_id") + ":" + Rows.uuid(rs, "subject_id"), Rows.uuid(rs, "teacher_id"));
			});
		List<Requirement> requirements = this.jdbc.sql("""
				select class_id, subject_id, teacher_id, periods_per_week, max_per_day, needs_double, room_type
				from subject_period_requirements where school_id = :s order by class_id, subject_id""")
			.param("s", schoolId)
			.query((rs, i) -> new Requirement(Rows.uuid(rs, "class_id"), Rows.uuid(rs, "subject_id"), Rows.uuid(rs, "teacher_id"),
					rs.getInt("periods_per_week"), rs.getInt("max_per_day"), rs.getBoolean("needs_double"), rs.getString("room_type")))
			.list();

		// rooms: every room of the school gets an index (a kept lesson may sit in an inactive one); only usable rooms have a real type
		List<UUID> roomIds = new ArrayList<>();
		List<Integer> roomTypes = new ArrayList<>();
		List<Integer> roomCapacities = new ArrayList<>();
		Map<UUID, Integer> roomIndex = new HashMap<>();
		this.jdbc.sql("select id, room_type, capacity, is_active, campus_id from rooms where school_id = :s order by name, id")
			.param("s", schoolId)
			.query((rs) -> {
				UUID id = Rows.uuid(rs, "id");
				UUID campus = Rows.uuid(rs, "campus_id");
				boolean usable = rs.getBoolean("is_active")
						&& (version.campusId() == null || campus == null || campus.equals(version.campusId()));
				roomIndex.put(id, roomIds.size());
				roomIds.add(id);
				roomTypes.add(usable ? RoomType.valueOf(rs.getString("room_type")).ordinal() : UNUSABLE_ROOM);
				Integer capacity = Rows.integer(rs, "capacity");
				roomCapacities.add((capacity != null) ? capacity : 0);
			});

		// the problem's own indexes
		Map<UUID, Integer> classIndex = new LinkedHashMap<>();
		Map<UUID, Integer> teacherIndex = new LinkedHashMap<>();
		Map<String, Integer> unitIndex = new LinkedHashMap<>();
		List<Unit> units = new ArrayList<>();
		List<UnitInfo> unitInfos = new ArrayList<>();
		List<BlockSpec> blocks = new ArrayList<>();
		int required = 0;
		int withoutTeacher = 0;
		int skipped = 0;
		int eligibleRequirements = 0;
		for (Requirement r : requirements) {
			String key = r.classId() + ":" + r.subjectId();
			if (!classSizes.containsKey(r.classId()) || !classSubjects.contains(key)) {
				skipped++;
				continue;
			}
			eligibleRequirements++;
			required += r.perWeek();
			int unit = unitIndex.computeIfAbsent(key, (k) -> {
				units.add(new Unit(index(classIndex, r.classId()), units.size(), r.maxPerDay()));
				unitInfos.add(new UnitInfo(r.classId(), r.subjectId()));
				return units.size() - 1;
			});
			int remaining = r.perWeek() - keptPerUnit.getOrDefault(key, 0);
			if (remaining <= 0) {
				continue;
			}
			UUID teacher = (r.teacherId() != null && activeTeachers.contains(r.teacherId())) ? r.teacherId() : null;
			if (teacher == null) {
				UUID fallback = subjectTeacher.get(key);
				teacher = (fallback != null && activeTeachers.contains(fallback)) ? fallback : null;
			}
			int teacherIdx = (teacher != null) ? index(teacherIndex, teacher) : -1;
			if (teacher == null) {
				withoutTeacher += remaining;
			}
			int type = (r.roomType() != null) ? RoomType.valueOf(r.roomType()).ordinal() : -1;
			int doubles = (r.needsDouble() && r.maxPerDay() >= 2) ? remaining / 2 : 0;
			for (int i = 0; i < doubles; i++) {
				blocks.add(BlockSpec.movable(unit, teacherIdx, 2, type));
			}
			for (int i = 0; i < remaining - 2 * doubles; i++) {
				blocks.add(BlockSpec.movable(unit, teacherIdx, 1, type));
			}
		}
		if (eligibleRequirements == 0) {
			throw new GenerationFailure("no_requirements");
		}
		// kept lessons inside the generated days are fixed blocks; the others stay in the draft but touch nothing here
		int keptLessons = 0;
		for (Existing e : kept) {
			Integer day = dayIndex.get(e.weekday());
			Integer period = periodIndex.get(e.periodId());
			if (day == null || period == null) {
				continue;
			}
			String key = e.classId() + ":" + e.subjectId();
			int unit = unitIndex.computeIfAbsent(key, (k) -> {
				units.add(new Unit(index(classIndex, e.classId()), units.size(), 8));
				unitInfos.add(new UnitInfo(e.classId(), e.subjectId()));
				return units.size() - 1;
			});
			List<UUID> teachers = entryTeachers.getOrDefault(e.id(), List.of());
			int[] teacherIdx = teachers.stream().mapToInt((t) -> index(teacherIndex, t)).toArray();
			Integer room = (e.roomId() != null) ? roomIndex.get(e.roomId()) : null;
			blocks.add(BlockSpec.fixed(unit, teacherIdx, day, period, (room != null) ? room : -1));
			keptLessons++;
		}
		int[] classSize = new int[classIndex.size()];
		classIndex.forEach((id, idx) -> classSize[idx] = classSizes.getOrDefault(id, 0));
		boolean[][] blocked = new boolean[teacherIndex.size()][days * periods];
		this.jdbc.sql("select teacher_id, weekday, period_no from teacher_unavailability where school_id = :s")
			.param("s", schoolId)
			.query((rs) -> {
				Integer t = teacherIndex.get(Rows.uuid(rs, "teacher_id"));
				Integer d = dayIndex.get(rs.getInt("weekday"));
				if (t == null || d == null) {
					return;
				}
				Integer periodNo = Rows.integer(rs, "period_no");
				if (periodNo == null) {
					for (int p = 0; p < periods; p++) {
						blocked[t][d * periods + p] = true;
					}
				}
				else if (periodNoIndex.containsKey(periodNo)) {
					blocked[t][d * periods + periodNoIndex.get(periodNo)] = true;
				}
			});
		Problem problem = new Problem(days, periods, doubleOk, classIndex.size(), classSize, teacherIndex.size(), blocked,
				roomTypes.stream().mapToInt(Integer::intValue).toArray(), roomCapacities.stream().mapToInt(Integer::intValue).toArray(), units,
				blocks);
		return new Loaded(problem, weekdays, periodIds, new ArrayList<>(teacherIndex.keySet()), roomIds, unitInfos, required, keptLessons,
				withoutTeacher, skipped, fingerprint);
	}

	/** Room type code of a room that no generated lesson may use (inactive, or on another campus). */
	static final int UNUSABLE_ROOM = 9;

	private static boolean keeps(ExistingLessons mode, Existing e) {
		return switch (mode) {
			case KEEP_ALL -> true;
			case KEEP_LOCKED -> e.pinned();
			case KEEP_NONE -> false;
		};
	}

	private static int index(Map<UUID, Integer> map, UUID id) {
		return map.computeIfAbsent(id, (k) -> map.size());
	}

	/** A digest of the draft's lessons (ids, row versions and locks): a run that finds it changed does not write. */
	String fingerprint(UUID versionId) {
		return this.jdbc.sql("""
				select md5(coalesce(string_agg(id::text || ':' || version || ':' || is_pinned, ',' order by id), ''))
				from timetable_entries where timetable_version_id = :v""")
			.param("v", versionId)
			.query(String.class)
			.single();
	}

	// --- writing -------------------------------------------------------------------------------------

	/**
	 * Replaces the draft's generated part with the placements, in the caller's transaction: locks the version (it must still be a
	 * DRAFT), refuses when the lessons changed since they were read, deletes the lessons that are not kept and inserts the new ones.
	 * Returns the number of lessons inserted. The unique indexes of the lessons stay the last word: a clash raises and nothing is kept.
	 */
	int apply(UUID schoolId, UUID versionId, StoredOptions options, Loaded loaded, List<Placement> placements) {
		VersionRow version = this.lookups.version(schoolId, versionId, true);
		if (version.status() != VersionStatus.DRAFT) {
			throw new GenerationFailure("version_not_draft");
		}
		if (!fingerprint(versionId).equals(loaded.fingerprint())) {
			throw new GenerationFailure("draft_changed");
		}
		switch (options.existing()) {
			case KEEP_NONE -> this.jdbc.sql("delete from timetable_entries where timetable_version_id = :v").param("v", versionId).update();
			case KEEP_LOCKED -> this.jdbc.sql("delete from timetable_entries where timetable_version_id = :v and not is_pinned")
				.param("v", versionId)
				.update();
			case KEEP_ALL -> {
			}
		}
		record Row(UUID id, UUID classId, UUID subjectId, UUID roomId, int weekday, UUID periodId, UUID teacherId) {
		}
		List<Row> rows = new ArrayList<>();
		for (Placement p : placements) {
			UnitInfo info = loaded.units().get(p.unit());
			UUID teacher = (p.teacher() >= 0) ? loaded.teacherIds().get(p.teacher()) : null;
			UUID room = (p.room() >= 0) ? loaded.roomIds().get(p.room()) : null;
			for (int i = 0; i < p.size(); i++) {
				rows.add(new Row(Ids.newId(), info.classId(), info.subjectId(), room, loaded.weekdays().get(p.day()),
						loaded.periodIds().get(p.period() + i), teacher));
			}
		}
		rows.sort(Comparator.comparing(Row::id));
		this.template.batchUpdate("""
				insert into timetable_entries (id, timetable_version_id, school_id, class_id, subject_id, room_id, weekday, period_id)
				values (?, ?, ?, ?, ?, ?, ?, ?)""", rows, 500, (PreparedStatement ps, Row r) -> {
			ps.setObject(1, r.id());
			ps.setObject(2, versionId);
			ps.setObject(3, schoolId);
			ps.setObject(4, r.classId());
			ps.setObject(5, r.subjectId());
			ps.setObject(6, r.roomId());
			ps.setInt(7, r.weekday());
			ps.setObject(8, r.periodId());
		});
		List<Row> withTeacher = rows.stream().filter((r) -> r.teacherId() != null).toList();
		this.template.batchUpdate("""
				insert into timetable_entry_teachers (entry_id, school_id, timetable_version_id, teacher_id, weekday, period_id, role)
				values (?, ?, ?, ?, ?, ?, 'LEAD')""", withTeacher, 500, (PreparedStatement ps, Row r) -> {
			ps.setObject(1, r.id());
			ps.setObject(2, schoolId);
			ps.setObject(3, versionId);
			ps.setObject(4, r.teacherId());
			ps.setInt(5, r.weekday());
			ps.setObject(6, r.periodId());
		});
		return rows.size();
	}

}
