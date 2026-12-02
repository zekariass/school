package com.nemaz.school.timetable.application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.timetable.application.TimetableModels.ClassCoverage;
import com.nemaz.school.timetable.application.TimetableModels.CoverageRow;
import com.nemaz.school.timetable.application.TimetableModels.CoverageStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The coverage check of the builder (D40): per class of a version, the periods placed for each subject against the weekly
 * periods its requirement asks for ({@code subject_period_requirements}). A row is COMPLETE when exactly as many are placed as
 * required, SHORT when fewer, EXTRA when more (or when the subject has no requirement); it also says whether one day holds more
 * lessons of the subject than {@code max_per_day} and whether a required double period (two consecutive lessons of the subject on
 * one day) is missing. A class is complete when nothing is short, extra, over the daily limit, missing a double or without a
 * teacher. Classes with neither requirements nor lessons are left out. Callers authorize ({@code school.timetable.manage}).
 */
@Service
@Transactional(readOnly = true)
public class CoverageService {

	private final JdbcClient jdbc;

	private final TimetableLookups lookups;

	CoverageService(JdbcClient jdbc, TimetableLookups lookups) {
		this.jdbc = jdbc;
		this.lookups = lookups;
	}

	public List<ClassCoverage> coverage(UUID schoolId, UUID versionId, UUID onlyClass) {
		TimetableLookups.VersionRow version = this.lookups.version(schoolId, versionId, false);
		Map<UUID, Map<UUID, Req>> requirements = new LinkedHashMap<>();
		this.jdbc.sql("""
				select r.class_id, r.subject_id, r.periods_per_week, r.max_per_day, r.needs_double from subject_period_requirements r
				join classes c on c.id = r.class_id and c.status = 'ACTIVE' and c.academic_year_id = :year
				where r.school_id = :school and (cast(:campus as uuid) is null or c.campus_id = cast(:campus as uuid))
				  and (cast(:class as uuid) is null or r.class_id = cast(:class as uuid))""")
			.param("school", schoolId)
			.param("year", version.academicYearId())
			.param("campus", version.campusId())
			.param("class", onlyClass)
			.query((rs) -> {
				requirements.computeIfAbsent(Rows.uuid(rs, "class_id"), (k) -> new HashMap<>())
					.put(Rows.uuid(rs, "subject_id"), new Req(rs.getInt("periods_per_week"), rs.getInt("max_per_day"), rs.getBoolean("needs_double")));
			});
		// the placed lessons: class, subject, weekday, period number
		Map<UUID, Map<UUID, List<int[]>>> placed = new HashMap<>();
		Map<UUID, Integer> withoutTeacher = new HashMap<>();
		this.jdbc.sql("""
				select e.class_id, e.subject_id, e.weekday, p.period_no,
				       not exists (select 1 from timetable_entry_teachers t where t.entry_id = e.id) as untaught
				from timetable_entries e join bell_periods p on p.id = e.period_id
				where e.timetable_version_id = :version and (cast(:class as uuid) is null or e.class_id = cast(:class as uuid))""")
			.param("version", versionId)
			.param("class", onlyClass)
			.query((rs) -> {
				UUID cls = Rows.uuid(rs, "class_id");
				placed.computeIfAbsent(cls, (k) -> new HashMap<>())
					.computeIfAbsent(Rows.uuid(rs, "subject_id"), (k) -> new ArrayList<>())
					.add(new int[] { rs.getInt("weekday"), rs.getInt("period_no") });
				if (rs.getBoolean("untaught")) {
					withoutTeacher.merge(cls, 1, Integer::sum);
				}
			});
		Map<UUID, String> classNames = new HashMap<>();
		Map<UUID, String> subjectNames = new HashMap<>();
		this.jdbc.sql("select id, name from classes where school_id = :s").param("s", schoolId).query((rs) -> {
			classNames.put(Rows.uuid(rs, "id"), rs.getString("name"));
		});
		this.jdbc.sql("select id, name from subjects where school_id = :s").param("s", schoolId).query((rs) -> {
			subjectNames.put(Rows.uuid(rs, "id"), rs.getString("name"));
		});
		TreeSet<UUID> classIds = new TreeSet<>(requirements.keySet());
		classIds.addAll(placed.keySet());
		List<ClassCoverage> out = new ArrayList<>();
		for (UUID classId : classIds) {
			Map<UUID, Req> reqs = requirements.getOrDefault(classId, Map.of());
			Map<UUID, List<int[]>> lessons = placed.getOrDefault(classId, Map.of());
			TreeSet<UUID> subjects = new TreeSet<>(reqs.keySet());
			subjects.addAll(lessons.keySet());
			List<CoverageRow> rows = new ArrayList<>();
			boolean complete = true;
			for (UUID subject : subjects) {
				Req req = reqs.get(subject);
				List<int[]> placedLessons = lessons.getOrDefault(subject, List.of());
				int busiest = busiestDay(placedLessons);
				int required = (req != null) ? req.perWeek() : 0;
				int maxPerDay = (req != null) ? req.maxPerDay() : 0;
				boolean over = req != null && busiest > req.maxPerDay();
				boolean doubleMissing = req != null && req.needsDouble() && !hasDouble(placedLessons);
				CoverageStatus status = (placedLessons.size() == required && req != null) ? CoverageStatus.COMPLETE
						: (placedLessons.size() < required) ? CoverageStatus.SHORT : CoverageStatus.EXTRA;
				complete &= status == CoverageStatus.COMPLETE && !over && !doubleMissing;
				rows.add(new CoverageRow(subject, subjectNames.get(subject), required, placedLessons.size(), busiest, maxPerDay, over,
						doubleMissing, status));
			}
			int untaught = withoutTeacher.getOrDefault(classId, 0);
			out.add(new ClassCoverage(classId, classNames.get(classId), rows, untaught, complete && untaught == 0));
		}
		out.sort((a, b) -> String.valueOf(a.className()).compareToIgnoreCase(String.valueOf(b.className())));
		return Collections.unmodifiableList(out);
	}

	private record Req(int perWeek, int maxPerDay, boolean needsDouble) {
	}

	private static int busiestDay(List<int[]> lessons) {
		Map<Integer, Integer> perDay = new HashMap<>();
		lessons.forEach((l) -> perDay.merge(l[0], 1, Integer::sum));
		return perDay.values().stream().mapToInt(Integer::intValue).max().orElse(0);
	}

	/** Two lessons of the subject on one day in consecutive periods. */
	private static boolean hasDouble(List<int[]> lessons) {
		for (int[] a : lessons) {
			for (int[] b : lessons) {
				if (a[0] == b[0] && b[1] == a[1] + 1) {
					return true;
				}
			}
		}
		return false;
	}

}
