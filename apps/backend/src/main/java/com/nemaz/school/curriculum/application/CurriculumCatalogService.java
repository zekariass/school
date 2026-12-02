package com.nemaz.school.curriculum.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.nemaz.school.curriculum.CurriculumCatalog;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reference lists of {@link CurriculumCatalog}: ACTIVE versions in force on the country's own date, of the education systems
 * of the country and the international ones (the rule of {@code CurriculumSchools}, without a school).
 */
@Service
@Transactional(readOnly = true)
class CurriculumCatalogService implements CurriculumCatalog {

	/** The versions offered to the country {@code :country} at {@code :now}: the date is the country's own. */
	private static final String OFFERED = """
			from curriculum_versions v
			join education_systems es on es.id = v.education_system_id and es.is_active and (es.country_code is null or es.country_code = :country)
			join countries c on c.code = :country
			where v.status = 'ACTIVE'
			  and v.effective_from <= (cast(:now as timestamptz) at time zone c.default_timezone)::date
			  and (v.effective_to is null or v.effective_to >= (cast(:now as timestamptz) at time zone c.default_timezone)::date)""";

	private final JdbcClient jdbc;

	private final ObjectiveRows rows;

	private final Clock clock;

	CurriculumCatalogService(JdbcClient jdbc, ObjectiveRows rows, Clock clock) {
		this.jdbc = jdbc;
		this.rows = rows;
		this.clock = clock;
	}

	private Timestamp now() {
		return Timestamp.from(this.clock.instant());
	}

	private SubjectOption subject(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new SubjectOption(rs.getObject("id", UUID.class), rs.getObject("curriculum_version_id", UUID.class), rs.getString("code"),
				this.rows.labels(rs.getString("name")));
	}

	private LevelOption level(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new LevelOption(rs.getObject("id", UUID.class), rs.getObject("curriculum_version_id", UUID.class), rs.getString("code"),
				this.rows.labels(rs.getString("name")), rs.getInt("sequence"));
	}

	@Override
	public List<SubjectOption> subjectsFor(String countryCode) {
		return this.jdbc.sql("select s.id, s.curriculum_version_id, s.code, s.name_i18n::text as name from curriculum_subjects s join ("
				+ "select v.id " + OFFERED + ") o on o.id = s.curriculum_version_id order by s.code, s.id limit :n")
			.param("country", countryCode)
			.param("now", now())
			.param("n", MAX_OPTIONS)
			.query((rs, i) -> subject(rs))
			.list();
	}

	@Override
	public List<LevelOption> levelsFor(String countryCode) {
		return this.jdbc.sql("select l.id, l.curriculum_version_id, l.code, l.name_i18n::text as name, l.sequence from academic_levels l join ("
				+ "select v.id " + OFFERED + ") o on o.id = l.curriculum_version_id order by l.curriculum_version_id, l.sequence, l.id limit :n")
			.param("country", countryCode)
			.param("now", now())
			.param("n", MAX_OPTIONS)
			.query((rs, i) -> level(rs))
			.list();
	}

	@Override
	public Optional<SubjectOption> offeredSubject(UUID subjectId, String countryCode) {
		return this.jdbc.sql("select s.id, s.curriculum_version_id, s.code, s.name_i18n::text as name from curriculum_subjects s join ("
				+ "select v.id " + OFFERED + ") o on o.id = s.curriculum_version_id where s.id = :id")
			.param("country", countryCode)
			.param("now", now())
			.param("id", subjectId)
			.query((rs, i) -> subject(rs))
			.optional();
	}

	@Override
	public Optional<LevelOption> offeredLevel(UUID levelId, String countryCode) {
		return this.jdbc.sql("select l.id, l.curriculum_version_id, l.code, l.name_i18n::text as name, l.sequence from academic_levels l join ("
				+ "select v.id " + OFFERED + ") o on o.id = l.curriculum_version_id where l.id = :id")
			.param("country", countryCode)
			.param("now", now())
			.param("id", levelId)
			.query((rs, i) -> level(rs))
			.optional();
	}

	@Override
	public Map<UUID, SubjectOption> subjects(Collection<UUID> subjectIds) {
		if (subjectIds.isEmpty()) {
			return Map.of();
		}
		return this.jdbc.sql("select id, curriculum_version_id, code, name_i18n::text as name from curriculum_subjects where id in (:ids)")
			.param("ids", subjectIds)
			.query((rs, i) -> subject(rs))
			.list()
			.stream()
			.collect(Collectors.toMap(SubjectOption::id, Function.identity()));
	}

	@Override
	public Map<UUID, LevelOption> levels(Collection<UUID> levelIds) {
		if (levelIds.isEmpty()) {
			return Map.of();
		}
		return this.jdbc.sql("select id, curriculum_version_id, code, name_i18n::text as name, sequence from academic_levels where id in (:ids)")
			.param("ids", levelIds)
			.query((rs, i) -> level(rs))
			.list()
			.stream()
			.collect(Collectors.toMap(LevelOption::id, Function.identity()));
	}

	@Override
	public Optional<LevelBounds> boundsOf(UUID levelId) {
		return this.jdbc.sql("select curriculum_version_id, sequence from academic_levels where id = :id")
			.param("id", levelId)
			.query((rs, i) -> new Object[] { rs.getObject("curriculum_version_id", UUID.class), rs.getInt("sequence") })
			.optional()
			.map((row) -> {
				List<UUID> below = this.jdbc.sql("select id from academic_levels where curriculum_version_id = :v and sequence <= :s limit :n")
					.param("v", row[0])
					.param("s", row[1])
					.param("n", MAX_OPTIONS)
					.query(UUID.class)
					.list();
				List<UUID> above = this.jdbc.sql("select id from academic_levels where curriculum_version_id = :v and sequence >= :s limit :n")
					.param("v", row[0])
					.param("s", row[1])
					.param("n", MAX_OPTIONS)
					.query(UUID.class)
					.list();
				return new LevelBounds(below, above);
			});
	}

}
