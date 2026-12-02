package com.nemaz.school.academic.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.academic.application.RolloverModels.ClassOverride;
import com.nemaz.school.academic.application.RolloverModels.Conflict;
import com.nemaz.school.academic.application.RolloverModels.MoveKind;
import com.nemaz.school.academic.application.RolloverModels.PlanTotals;
import com.nemaz.school.academic.application.RolloverModels.PlannedClass;
import com.nemaz.school.academic.application.RolloverModels.PlannedMove;
import com.nemaz.school.academic.application.RolloverModels.RolloverOptions;
import com.nemaz.school.academic.application.RolloverModels.RolloverPlan;
import com.nemaz.school.academic.application.RolloverModels.SkippedStudent;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Works out, from the school's data as it is now, what a rollover from one academic year to the next would do. The preview shows
 * this plan; the commit computes it again and refuses to run when its {@linkplain RolloverPlan#fingerprint() fingerprint}
 * differs, so what an administrator confirmed is what runs. Reads only.
 * <ul>
 * <li><b>Source classes:</b> the HOMEROOM classes of the old year. An archived class, a class the request skips and a class without
 * a grade level are left alone; the last is reported as a conflict. A request may send a class's promoted students to another grade
 * level than the next one.</li>
 * <li><b>Students:</b> the ACTIVE members of a source class whose school enrollment is ACTIVE. Others (withdrawn, transferred,
 * graduated) are skipped and stay as they are. A student who is in two source classes is skipped (conflict). A held-back student
 * repeats the grade; any other goes to the next ACTIVE grade level by {@code sequence}, or graduates when there is none.</li>
 * <li><b>Classes of the new year:</b> one per (target grade level, name, campus), shared by every source class that feeds it
 * (the repeaters of 8A and the promoted 7A are the same 8A); an existing ACTIVE HOMEROOM class of the new year with that grade
 * level, name (case-insensitive) and campus is reused instead of creating a duplicate.</li>
 * </ul>
 */
@Component
@Transactional(readOnly = true)
class RolloverPlanner {

	private final JdbcClient jdbc;

	RolloverPlanner(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	RolloverPlan plan(UUID schoolId, UUID fromYearId, UUID toYearId, RolloverOptions options) {
		List<Grade> grades = this.jdbc.sql("select id, name, code, sequence from grade_levels where school_id = :s and is_active order by sequence")
			.param("s", schoolId)
			.query((rs, i) -> new Grade(Rows.uuid(rs, "id"), rs.getString("name"), rs.getString("code"), rs.getInt("sequence")))
			.list();
		Map<UUID, Grade> allGrades = new HashMap<>();
		this.jdbc.sql("select id, name, code, sequence from grade_levels where school_id = :s")
			.param("s", schoolId)
			.query((rs, i) -> new Grade(Rows.uuid(rs, "id"), rs.getString("name"), rs.getString("code"), rs.getInt("sequence")))
			.list()
			.forEach((g) -> allGrades.put(g.id(), g));
		List<Source> sources = this.jdbc.sql("""
				select id, name, campus_id, grade_level_id, status from classes
				where school_id = :s and academic_year_id = :from and class_type = 'HOMEROOM' order by lower(name), id""")
			.param("s", schoolId)
			.param("from", fromYearId)
			.query((rs, i) -> new Source(Rows.uuid(rs, "id"), rs.getString("name"), Rows.uuid(rs, "campus_id"),
					Rows.uuid(rs, "grade_level_id"), "ARCHIVED".equals(rs.getString("status"))))
			.list();
		Map<UUID, List<Member>> members = new LinkedHashMap<>();
		this.jdbc.sql("""
				select cs.class_id, cs.student_id,
				       exists (select 1 from school_students ss where ss.school_id = cs.school_id and ss.student_id = cs.student_id
				               and ss.status = 'ACTIVE') as enrolled
				from class_students cs join classes c on c.id = cs.class_id and c.school_id = cs.school_id
				where c.school_id = :s and c.academic_year_id = :from and c.class_type = 'HOMEROOM' and cs.status = 'ACTIVE'
				order by cs.class_id, cs.student_id""")
			.param("s", schoolId)
			.param("from", fromYearId)
			.query((rs, i) -> {
				members.computeIfAbsent(Rows.uuid(rs, "class_id"), (k) -> new ArrayList<>())
					.add(new Member(Rows.uuid(rs, "student_id"), rs.getBoolean("enrolled")));
				return null;
			})
			.list();
		Map<UUID, Integer> classesOfStudent = new HashMap<>();
		members.values().forEach((list) -> list.forEach((m) -> classesOfStudent.merge(m.studentId(), 1, Integer::sum)));
		Set<UUID> heldBack = new HashSet<>(options.heldBackStudentIds());
		Map<UUID, ClassOverride> overrides = new HashMap<>();
		List<Conflict> conflicts = new ArrayList<>();
		Set<UUID> sourceIds = new HashSet<>();
		sources.forEach((s) -> sourceIds.add(s.id()));
		for (ClassOverride o : options.classOverrides()) {
			if (!sourceIds.contains(o.sourceClassId())) {
				conflicts.add(new Conflict("OVERRIDE_UNKNOWN_CLASS", o.sourceClassId(), null));
			}
			else {
				overrides.put(o.sourceClassId(), o);
			}
			if (o.targetGradeLevelId() != null && !allGrades.containsKey(o.targetGradeLevelId())) {
				throw ApiException.notFound("academic.grade_not_found");
			}
		}

		Set<UUID> seenStudents = new HashSet<>();
		Map<String, UUID> existing = new HashMap<>();
		Set<String> newTargets = new TreeSet<>();
		Set<UUID> reusedTargets = new HashSet<>();
		List<PlannedClass> classes = new ArrayList<>();
		int promoted = 0;
		int repeating = 0;
		int graduating = 0;
		int skippedStudents = 0;
		for (Source source : sources) {
			ClassOverride override = overrides.get(source.id());
			Grade grade = (source.gradeLevelId() != null) ? allGrades.get(source.gradeLevelId()) : null;
			String skip = null;
			if (source.archived()) {
				skip = "CLASS_ARCHIVED";
			}
			else if (override != null && Boolean.TRUE.equals(override.skip())) {
				skip = "SKIPPED_BY_REQUEST";
			}
			else if (grade == null) {
				skip = "NO_GRADE_LEVEL";
				conflicts.add(new Conflict("CLASS_NO_GRADE_LEVEL", source.id(), null));
			}
			List<Member> list = members.getOrDefault(source.id(), List.of());
			if (skip != null) {
				// the students of a class that is left alone still count as seen: a second class must not move them
				list.forEach((m) -> seenStudents.add(m.studentId()));
				classes.add(new PlannedClass(source.id(), source.name(), source.gradeLevelId(), (grade != null) ? grade.name() : null,
						"SKIPPED", skip, List.of(), List.of()));
				continue;
			}
			Grade next = (override != null && override.targetGradeLevelId() != null) ? allGrades.get(override.targetGradeLevelId())
					: nextGrade(grades, grade);
			Map<MoveKind, List<UUID>> byKind = new LinkedHashMap<>();
			byKind.put(MoveKind.PROMOTE, new ArrayList<>());
			byKind.put(MoveKind.REPEAT, new ArrayList<>());
			byKind.put(MoveKind.GRADUATE, new ArrayList<>());
			List<SkippedStudent> skipped = new ArrayList<>();
			for (Member m : list) {
				seenStudents.add(m.studentId());
				if (!m.enrolled()) {
					skipped.add(new SkippedStudent(m.studentId(), "NOT_ENROLLED"));
				}
				else if (classesOfStudent.get(m.studentId()) > 1) {
					skipped.add(new SkippedStudent(m.studentId(), "MULTIPLE_CLASSES"));
				}
				else if (heldBack.contains(m.studentId())) {
					byKind.get(MoveKind.REPEAT).add(m.studentId());
				}
				else if (next != null) {
					byKind.get(MoveKind.PROMOTE).add(m.studentId());
				}
				else {
					byKind.get(MoveKind.GRADUATE).add(m.studentId());
				}
			}
			List<PlannedMove> moves = new ArrayList<>();
			for (Map.Entry<MoveKind, List<UUID>> e : byKind.entrySet()) {
				if (e.getValue().isEmpty()) {
					continue;
				}
				switch (e.getKey()) {
					case GRADUATE -> {
						moves.add(new PlannedMove(MoveKind.GRADUATE, null, null, null, null, List.copyOf(e.getValue())));
						graduating += e.getValue().size();
					}
					case REPEAT -> {
						moves.add(target(schoolId, toYearId, source, grade, source.name(), MoveKind.REPEAT, e.getValue(), existing,
								newTargets, reusedTargets));
						repeating += e.getValue().size();
					}
					case PROMOTE -> {
						String name = (override != null && override.name() != null && !override.name().isBlank())
								? override.name().trim() : suggestedName(source.name(), grade.code(), next.code(), grade.id().equals(next.id()));
						moves.add(target(schoolId, toYearId, source, next, name, MoveKind.PROMOTE, e.getValue(), existing, newTargets,
								reusedTargets));
						promoted += e.getValue().size();
					}
				}
			}
			skippedStudents += skipped.size();
			skipped.stream().filter((s) -> "MULTIPLE_CLASSES".equals(s.reason())).forEach((s) -> {
				if (conflicts.stream().noneMatch((c) -> "MULTIPLE_CLASSES".equals(c.code()) && s.studentId().equals(c.studentId()))) {
					conflicts.add(new Conflict("MULTIPLE_CLASSES", null, s.studentId()));
				}
			});
			classes.add(new PlannedClass(source.id(), source.name(), source.gradeLevelId(), grade.name(),
					moves.isEmpty() ? "EMPTY" : "PLANNED", null, List.copyOf(moves), List.copyOf(skipped)));
		}
		for (UUID held : new TreeSet<>(heldBack)) {
			if (!seenStudents.contains(held)) {
				conflicts.add(new Conflict("HELD_BACK_NOT_FOUND", null, held));
			}
		}
		PlanTotals totals = new PlanTotals(sources.size(), newTargets.size(), reusedTargets.size(), promoted, repeating, graduating,
				skippedStudents, conflicts.size());
		return new RolloverPlan(List.copyOf(classes), List.copyOf(conflicts), totals, fingerprint(classes, options));
	}

	private PlannedMove target(UUID schoolId, UUID toYearId, Source source, Grade grade, String name, MoveKind kind,
			List<UUID> students, Map<String, UUID> existing, Set<String> newTargets, Set<UUID> reusedTargets) {
		String key = key(grade.id(), name, source.campusId());
		UUID found = existing.computeIfAbsent(key, (k) -> findExisting(schoolId, toYearId, grade.id(), name, source.campusId()));
		if (found != null) {
			reusedTargets.add(found);
		}
		else {
			newTargets.add(key);
		}
		return new PlannedMove(kind, grade.id(), grade.name(), name, found, List.copyOf(students));
	}

	/** The ACTIVE HOMEROOM class of the new year with this grade level, name and campus, oldest first; null when there is none. */
	UUID findExisting(UUID schoolId, UUID toYearId, UUID gradeLevelId, String name, UUID campusId) {
		return this.jdbc.sql("""
				select id from classes where school_id = :s and academic_year_id = :year and class_type = 'HOMEROOM'
				  and status = 'ACTIVE' and grade_level_id = :grade and lower(name) = lower(:name)
				  and campus_id is not distinct from cast(:campus as uuid)
				order by created_at, id limit 1""")
			.param("s", schoolId)
			.param("year", toYearId)
			.param("grade", gradeLevelId)
			.param("name", name)
			.param("campus", campusId)
			.query(UUID.class)
			.optional()
			.orElse(null);
	}

	static String key(UUID gradeLevelId, String name, UUID campusId) {
		return gradeLevelId + "|" + name.trim().toLowerCase(Locale.ROOT) + "|" + ((campusId != null) ? campusId : "-");
	}

	/** The active grade level with the smallest sequence above the class's own; null when it is the final one. */
	static Grade nextGrade(List<Grade> activeGrades, Grade current) {
		Grade next = null;
		for (Grade g : activeGrades) {
			if (g.sequence() > current.sequence() && (next == null || g.sequence() < next.sequence())) {
				next = g;
			}
		}
		return next;
	}

	/**
	 * The name of the promoted class: when the source name starts with its grade's code ("8A" for code "8"), the code is replaced by
	 * the target's ("9A"); a code that ends in a digit is not matched inside a longer number ("10A" is not a "1" class). Anything else
	 * keeps its name (the administrator can name the class in the request). The same grade keeps the name.
	 */
	static String suggestedName(String sourceName, String sourceCode, String targetCode, boolean sameGrade) {
		String name = sourceName.trim();
		if (sameGrade || sourceCode == null || sourceCode.isBlank() || targetCode == null || targetCode.isBlank()) {
			return name;
		}
		String code = sourceCode.trim();
		if (name.length() < code.length() || !name.regionMatches(true, 0, code, 0, code.length())) {
			return name;
		}
		String rest = name.substring(code.length());
		if (Character.isDigit(code.charAt(code.length() - 1)) && !rest.isEmpty() && Character.isDigit(rest.charAt(0))) {
			return name;
		}
		return targetCode.trim() + rest;
	}

	private static String fingerprint(List<PlannedClass> classes, RolloverOptions options) {
		List<String> lines = new ArrayList<>();
		for (PlannedClass c : classes) {
			lines.add("C|" + c.sourceClassId() + "|" + c.status() + "|" + c.skipReason());
			for (PlannedMove m : c.moves()) {
				lines.add("M|" + c.sourceClassId() + "|" + m.kind() + "|" + m.targetGradeLevelId() + "|"
						+ ((m.targetClassName() != null) ? m.targetClassName().trim().toLowerCase(Locale.ROOT) : "") + "|" + m.existingClassId());
				m.studentIds().forEach((s) -> lines.add("S|" + c.sourceClassId() + "|" + m.kind() + "|" + s));
			}
			c.skippedStudents().forEach((s) -> lines.add("K|" + c.sourceClassId() + "|" + s.studentId() + "|" + s.reason()));
		}
		lines.add("O|" + options.copyLeadTeacher());
		java.util.Collections.sort(lines);
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
			return java.util.HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	record Grade(UUID id, String name, String code, int sequence) {
	}

	private record Source(UUID id, String name, UUID campusId, UUID gradeLevelId, boolean archived) {
	}

	private record Member(UUID studentId, boolean enrolled) {
	}

}
