package com.nemaz.school.tutors.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.curriculum.CurriculumCatalog;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AreaRef;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AvailabilityView;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumSubjectRef;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectorySubject;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LevelRef;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationView;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateUnit;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateView;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SettingsView;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads the directory parts of a tutor (settings, subjects with their curriculum link, places, weekly pattern) into the views the
 * tutor's own profile and the public profile share. Plain reads: the callers have decided who may see them. Only area-level places
 * and the tutor's own words are read, never a contact field.
 */
@Component
class TutorDirectoryData {

	private static final TypeReference<Map<String, String>> LABELS = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final CurriculumCatalog catalog;

	private final JsonMapper json;

	TutorDirectoryData(JdbcClient jdbc, CurriculumCatalog catalog, JsonMapper json) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.json = json;
	}

	Map<String, String> labels(String jsonText) {
		return (jsonText == null) ? Map.of() : this.json.readValue(jsonText, LABELS);
	}

	// --- settings ----------------------------------------------------------------------------------

	SettingsView settings(UUID tutorId) {
		return this.jdbc.sql("""
				select teaches_online, teaches_in_person, service_radius_km, age_groups, rate_from_minor, rate_unit, currency_code, accepting_learners
				  from tutor_profiles where user_id = :id""")
			.param("id", tutorId)
			.query((rs, i) -> settings(rs))
			.single();
	}

	/** The settings of a row that selected the columns of {@link #settings(UUID)}. */
	static SettingsView settings(ResultSet rs) throws SQLException {
		return new SettingsView(rs.getBoolean("teaches_online"), rs.getBoolean("teaches_in_person"), Rows.integer(rs, "service_radius_km"),
				ageGroups(rs), rate(rs), rs.getBoolean("accepting_learners"));
	}

	static RateView rate(ResultSet rs) throws SQLException {
		long minor = rs.getLong("rate_from_minor");
		if (rs.wasNull()) {
			return null;
		}
		return new RateView(minor, RateUnit.valueOf(rs.getString("rate_unit")), rs.getString("currency_code").trim());
	}

	private static List<AgeGroup> ageGroups(ResultSet rs) throws SQLException {
		java.sql.Array array = rs.getArray("age_groups");
		if (array == null) {
			return List.of();
		}
		List<AgeGroup> groups = new ArrayList<>();
		for (Object o : (Object[]) array.getArray()) {
			groups.add(AgeGroup.valueOf((String) o));
		}
		groups.sort(java.util.Comparator.naturalOrder());
		return groups;
	}

	// --- subjects ----------------------------------------------------------------------------------

	record SubjectRow(UUID id, String name, UUID curriculumSubjectId, UUID levelFromId, UUID levelToId) {
	}

	List<SubjectRow> subjectRows(UUID tutorId) {
		return this.jdbc.sql("""
				select id, subject_name, curriculum_subject_id, level_from_id, level_to_id from tutor_subjects
				 where tutor_id = :t order by lower(subject_name), id""")
			.param("t", tutorId)
			.query((rs, i) -> new SubjectRow(Rows.uuid(rs, "id"), rs.getString("subject_name"), Rows.uuid(rs, "curriculum_subject_id"),
					Rows.uuid(rs, "level_from_id"), Rows.uuid(rs, "level_to_id")))
			.list();
	}

	/** The tutor's subjects with the curriculum subject and levels named (what a family sees). */
	List<DirectorySubject> directorySubjects(UUID tutorId) {
		return directorySubjects(subjectRows(tutorId));
	}

	/** The subjects of several tutors (cards), the curriculum read once for the whole page. */
	Map<UUID, List<DirectorySubject>> directorySubjectsOf(Collection<UUID> tutorIds) {
		Map<UUID, List<DirectorySubject>> result = new LinkedHashMap<>();
		if (tutorIds.isEmpty()) {
			return result;
		}
		Map<UUID, List<SubjectRow>> rows = new LinkedHashMap<>();
		this.jdbc.sql("""
				select id, tutor_id, subject_name, curriculum_subject_id, level_from_id, level_to_id from tutor_subjects
				 where tutor_id in (:ids) order by tutor_id, lower(subject_name), id""")
			.param("ids", tutorIds)
			.query((rs, i) -> {
				rows.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>())
					.add(new SubjectRow(Rows.uuid(rs, "id"), rs.getString("subject_name"), Rows.uuid(rs, "curriculum_subject_id"), Rows.uuid(rs, "level_from_id"),
							Rows.uuid(rs, "level_to_id")));
				return null;
			})
			.list();
		List<SubjectRow> all = rows.values().stream().flatMap(List::stream).toList();
		List<DirectorySubject> named = directorySubjects(all);
		int at = 0;
		for (Map.Entry<UUID, List<SubjectRow>> e : rows.entrySet()) {
			result.put(e.getKey(), named.subList(at, at + e.getValue().size()));
			at += e.getValue().size();
		}
		return result;
	}

	/** The ISO days (1 = Monday) that have an active weekly window, per tutor. */
	Map<UUID, List<Integer>> availableDays(Collection<UUID> tutorIds) {
		Map<UUID, List<Integer>> result = new LinkedHashMap<>();
		if (tutorIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("select distinct tutor_id, day_of_week from tutor_availability where tutor_id in (:ids) and is_active order by tutor_id, day_of_week")
			.param("ids", tutorIds)
			.query((rs, i) -> {
				result.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>()).add(rs.getInt("day_of_week"));
				return null;
			})
			.list();
		return result;
	}

	private List<DirectorySubject> directorySubjects(List<SubjectRow> rows) {
		Set<UUID> subjectIds = new LinkedHashSet<>();
		Set<UUID> levelIds = new LinkedHashSet<>();
		for (SubjectRow row : rows) {
			if (row.curriculumSubjectId() != null) {
				subjectIds.add(row.curriculumSubjectId());
			}
			if (row.levelFromId() != null) {
				levelIds.add(row.levelFromId());
			}
			if (row.levelToId() != null) {
				levelIds.add(row.levelToId());
			}
		}
		Map<UUID, CurriculumCatalog.SubjectOption> subjects = this.catalog.subjects(subjectIds);
		Map<UUID, CurriculumCatalog.LevelOption> levels = this.catalog.levels(levelIds);
		List<DirectorySubject> result = new ArrayList<>();
		for (SubjectRow row : rows) {
			CurriculumCatalog.SubjectOption s = (row.curriculumSubjectId() == null) ? null : subjects.get(row.curriculumSubjectId());
			CurriculumCatalog.LevelOption from = (row.levelFromId() == null) ? null : levels.get(row.levelFromId());
			CurriculumCatalog.LevelOption to = (row.levelToId() == null) ? null : levels.get(row.levelToId());
			result.add(new DirectorySubject(row.name(), (s == null) ? null : new CurriculumSubjectRef(s.id(), s.code(), s.name()), levelRef(from), levelRef(to)));
		}
		return result;
	}

	private static LevelRef levelRef(CurriculumCatalog.LevelOption level) {
		return (level == null) ? null : new LevelRef(level.id(), level.code(), level.name(), level.sequence());
	}

	// --- places ------------------------------------------------------------------------------------

	/** The tutor's places: each area with its parents (nearest first) and the neighbourhood name; the primary one first. */
	List<LocationView> locations(UUID tutorId) {
		Map<UUID, List<AreaRef>> chains = new LinkedHashMap<>();
		this.jdbc.sql("""
				with recursive chain as (
				  select a.id as leaf, a.id, a.parent_id, a.level, a.name_i18n::text as name, 0 as depth
				    from administrative_areas a join tutor_locations l on l.administrative_area_id = a.id where l.tutor_id = :t
				  union all
				  select c.leaf, p.id, p.parent_id, p.level, p.name_i18n::text, c.depth + 1
				    from chain c join administrative_areas p on p.id = c.parent_id)
				select leaf, id, level, name from chain order by leaf, depth""")
			.param("t", tutorId)
			.query((rs, i) -> {
				chains.computeIfAbsent(Rows.uuid(rs, "leaf"), (k) -> new ArrayList<>())
					.add(new AreaRef(Rows.uuid(rs, "id"), rs.getInt("level"), labels(rs.getString("name"))));
				return null;
			})
			.list();
		return this.jdbc.sql("""
				select l.id, l.administrative_area_id, l.neighbourhood, l.is_primary from tutor_locations l
				 where l.tutor_id = :t order by l.is_primary desc, l.created_at, l.id""")
			.param("t", tutorId)
			.query((rs, i) -> {
				List<AreaRef> chain = chains.getOrDefault(Rows.uuid(rs, "administrative_area_id"), List.of());
				return new LocationView(Rows.uuid(rs, "id"), chain.get(0), List.copyOf(chain.subList(1, chain.size())), rs.getString("neighbourhood"),
						rs.getBoolean("is_primary"));
			})
			.list();
	}

	/** The area of each place of several tutors (no parents), for search cards. */
	Map<UUID, List<AreaRef>> areasOf(Collection<UUID> tutorIds) {
		Map<UUID, List<AreaRef>> result = new LinkedHashMap<>();
		if (tutorIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("""
				select l.tutor_id, a.id, a.level, a.name_i18n::text as name from tutor_locations l
				  join administrative_areas a on a.id = l.administrative_area_id
				 where l.tutor_id in (:ids) order by l.tutor_id, l.is_primary desc, l.created_at, l.id""")
			.param("ids", tutorIds)
			.query((rs, i) -> {
				result.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>())
					.add(new AreaRef(Rows.uuid(rs, "id"), rs.getInt("level"), labels(rs.getString("name"))));
				return null;
			})
			.list();
		return result;
	}

	// --- weekly pattern ----------------------------------------------------------------------------

	/**
	 * The zone a tutor's days are counted in: the zone of their first active weekly window, else the default zone of their country (a
	 * tutor teaches from one place, so the windows share a zone in practice; each window is still read in its own zone).
	 */
	java.time.ZoneId zoneOf(UUID tutorId, String countryCode) {
		String id = this.jdbc.sql("select timezone from tutor_availability where tutor_id = :t and is_active order by day_of_week, start_time, id limit 1")
			.param("t", tutorId)
			.query(String.class)
			.optional()
			.orElseGet(() -> this.jdbc.sql("select default_timezone from countries where code = :c").param("c", countryCode).query(String.class).single());
		return java.time.ZoneId.of(id);
	}

	List<AvailabilityView> availability(UUID tutorId, boolean activeOnly) {
		return this.jdbc.sql("""
				select id, day_of_week, start_time, end_time, timezone, is_active from tutor_availability
				 where tutor_id = :t""" + (activeOnly ? " and is_active" : "") + " order by day_of_week, start_time, id")
			.param("t", tutorId)
			.query((rs, i) -> new AvailabilityView(Rows.uuid(rs, "id"), rs.getInt("day_of_week"), rs.getObject("start_time", LocalTime.class),
					rs.getObject("end_time", LocalTime.class), rs.getString("timezone"), rs.getBoolean("is_active")))
			.list();
	}

}
