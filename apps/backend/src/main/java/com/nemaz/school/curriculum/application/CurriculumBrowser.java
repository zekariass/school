package com.nemaz.school.curriculum.application;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.curriculum.ObjectiveRef;
import com.nemaz.school.curriculum.application.CurriculumModels.EducationSystemView;
import com.nemaz.school.curriculum.application.CurriculumModels.LevelView;
import com.nemaz.school.curriculum.application.CurriculumModels.PlatformVersionView;
import com.nemaz.school.curriculum.application.CurriculumModels.SubjectView;
import com.nemaz.school.curriculum.application.CurriculumModels.TopicView;
import com.nemaz.school.curriculum.application.CurriculumModels.VersionView;
import com.nemaz.school.curriculum.application.CurriculumSchools.SchoolInfo;
import com.nemaz.school.curriculum.domain.VersionWindow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The read side of the curriculum: the objective picker (what a school may browse) and the platform's own list of versions.
 * Read-only SQL; the callers have already checked who may ask. A school sees only ACTIVE and RETIRED versions of the education
 * systems it may use (its own, else an international one or one of its country); a draft is never shown to a school.
 */
@Service
@Transactional(readOnly = true)
public class CurriculumBrowser {

	private static final int MAX_BOUNDED_LIST = 200;

	private static final int MIN_SEARCH = 2;

	private static final int MAX_SEARCH = 100;

	private final JdbcClient jdbc;

	private final ObjectiveRows objectives;

	private final Clock clock;

	CurriculumBrowser(JdbcClient jdbc, ObjectiveRows objectives, Clock clock) {
		this.jdbc = jdbc;
		this.objectives = objectives;
		this.clock = clock;
	}

	/** The versions the school may browse, newest first. RETIRED ones only when asked for (historic alignment). */
	public List<VersionView> versions(SchoolInfo school, boolean includeRetired) {
		LocalDate today = school.today(this.clock);
		return this.jdbc.sql("""
				select v.id, v.name, v.version_label, v.effective_from, v.effective_to, v.status, es.id as system_id,
				       es.code as system_code, es.name as system_name, es.country_code as system_country
				from curriculum_versions v join education_systems es on es.id = v.education_system_id
				join schools s on s.id = :school
				where (v.status = 'ACTIVE' or (:retired and v.status = 'RETIRED')) and\s""" + CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL
				+ """

				order by v.effective_from desc, v.id desc limit :n""")
			.param("school", school.id())
			.param("retired", includeRetired)
			.param("n", MAX_BOUNDED_LIST)
			.query((rs, i) -> new VersionView(Rows.uuid(rs, "id"), system(rs), rs.getString("name"), rs.getString("version_label"),
					Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"), rs.getString("status"),
					VersionWindow.effectiveOn(rs.getString("status"), Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"),
							today)))
			.list();
	}

	/** 404 unless the version is one the school may browse (an unknown id, a draft and another system's version look the same). */
	public void requireVersion(SchoolInfo school, UUID versionId) {
		boolean visible = this.jdbc.sql("""
				select exists (select 1 from curriculum_versions v join education_systems es on es.id = v.education_system_id
				               join schools s on s.id = :school
				               where v.id = :version and v.status in ('ACTIVE', 'RETIRED') and\s""" + CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL
				+ ")")
			.param("school", school.id())
			.param("version", versionId)
			.query(Boolean.class)
			.single();
		if (!visible) {
			throw ApiException.notFound("curriculum.version_not_found");
		}
	}

	public List<LevelView> levels(UUID versionId) {
		return this.jdbc.sql("""
				select id, code, name_i18n::text as name, sequence, typical_age_min, typical_age_max from academic_levels
				where curriculum_version_id = :version order by sequence, id limit :n""")
			.param("version", versionId)
			.param("n", MAX_BOUNDED_LIST)
			.query((rs, i) -> new LevelView(Rows.uuid(rs, "id"), rs.getString("code"), this.objectives.labels(rs.getString("name")),
					rs.getInt("sequence"), Rows.integer(rs, "typical_age_min"), Rows.integer(rs, "typical_age_max")))
			.list();
	}

	public List<SubjectView> subjects(UUID versionId) {
		return this.jdbc.sql("""
				select id, code, name_i18n::text as name from curriculum_subjects
				where curriculum_version_id = :version order by code, id limit :n""")
			.param("version", versionId)
			.param("n", MAX_BOUNDED_LIST)
			.query((rs, i) -> new SubjectView(Rows.uuid(rs, "id"), rs.getString("code"), this.objectives.labels(rs.getString("name"))))
			.list();
	}

	/**
	 * Topics of a version in teaching order. With {@code parentTopicId} its children; without, the top-level topics. Optional
	 * subject and level filters. A filter that matches nothing (also an id of another version) gives an empty page.
	 */
	public CursorPage<TopicView> topics(UUID versionId, UUID subjectId, UUID levelId, UUID parentTopicId, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("""
				select t.id, t.curriculum_subject_id, t.academic_level_id, t.parent_topic_id, t.code, t.title_i18n::text as title,
				       t.sequence,
				       exists (select 1 from curriculum_topics c where c.parent_topic_id = t.id) as has_children,
				       (select count(*) from learning_objectives o where o.curriculum_topic_id = t.id) as objective_count
				from curriculum_topics t where t.curriculum_version_id = :version""");
		List<Object[]> params = new ArrayList<>();
		if (subjectId != null) {
			sql.append(" and t.curriculum_subject_id = :subject");
			params.add(new Object[] { "subject", subjectId });
		}
		if (levelId != null) {
			sql.append(" and t.academic_level_id = :level");
			params.add(new Object[] { "level", levelId });
		}
		if (parentTopicId != null) {
			sql.append(" and t.parent_topic_id = :parent");
			params.add(new Object[] { "parent", parentTopicId });
		}
		else {
			sql.append(" and t.parent_topic_id is null");
		}
		if (cursor != null) {
			List<String> position = Cursors.decode(cursor, 2);
			sql.append(" and (t.sequence, t.id) > (:afterSequence, :afterId)");
			params.add(new Object[] { "afterSequence", intOf(position.get(0)) });
			params.add(new Object[] { "afterId", uuidOf(position.get(1)) });
		}
		sql.append(" order by t.sequence, t.id limit :n");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString()).param("version", versionId).param("n", size + 1);
		for (Object[] p : params) {
			spec = spec.param((String) p[0], p[1]);
		}
		List<TopicRow> rows = spec.query((rs, i) -> new TopicRow(new TopicView(Rows.uuid(rs, "id"),
				Rows.uuid(rs, "curriculum_subject_id"), Rows.uuid(rs, "academic_level_id"), Rows.uuid(rs, "parent_topic_id"),
				rs.getString("code"), this.objectives.labels(rs.getString("title")), rs.getInt("sequence"),
				rs.getBoolean("has_children"), rs.getLong("objective_count")))).list();
		return CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(String.valueOf(r.topic().sequence()), r.topic().id().toString()))
			.map(TopicRow::topic);
	}

	private record TopicRow(TopicView topic) {
	}

	/** The objectives directly under one topic of the version, in teaching order. */
	public CursorPage<ObjectiveRef> objectivesOf(UUID versionId, UUID topicId, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("select " + ObjectiveRows.COLUMNS + " from " + ObjectiveRows.FROM
				+ " where o.curriculum_version_id = :version and o.curriculum_topic_id = :topic");
		if (cursor != null) {
			sql.append(" and (o.sequence, o.id) > (:afterSequence, :afterId)");
		}
		sql.append(" order by o.sequence, o.id limit :n");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString()).param("version", versionId).param("topic", topicId).param("n", size + 1);
		if (cursor != null) {
			List<String> position = Cursors.decode(cursor, 2);
			spec = spec.param("afterSequence", intOf(position.get(0))).param("afterId", uuidOf(position.get(1)));
		}
		List<SequencedObjective> rows = spec
			.query((rs, i) -> new SequencedObjective(this.objectives.map(rs), rs.getInt("sequence")))
			.list();
		return CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(String.valueOf(r.sequence()), r.objective().id().toString()))
			.map(SequencedObjective::objective);
	}

	private record SequencedObjective(ObjectiveRef objective, int sequence) {
	}

	/**
	 * Free-text search over objective codes, standard references and descriptions (every language) in the versions of the school
	 * that are in force today, so that every hit can be tagged. Results are in creation order (keyset on the id).
	 */
	public CursorPage<ObjectiveRef> search(SchoolInfo school, String query, UUID versionId, UUID subjectId, UUID levelId, String cursor,
			Integer limit) {
		String text = (query == null) ? "" : query.strip();
		if (text.codePointCount(0, text.length()) < MIN_SEARCH || text.codePointCount(0, text.length()) > MAX_SEARCH) {
			throw ApiException.unprocessable("curriculum.search_invalid", MIN_SEARCH, MAX_SEARCH);
		}
		int size = Cursors.clampLimit(limit);
		String pattern = "%" + text.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
		LocalDate today = school.today(this.clock);
		StringBuilder sql = new StringBuilder("select " + ObjectiveRows.COLUMNS + " from " + ObjectiveRows.FROM + """

				join curriculum_versions v on v.id = o.curriculum_version_id
				join education_systems es on es.id = v.education_system_id
				join schools s on s.id = :school
				where v.status = 'ACTIVE' and v.effective_from <= :today and (v.effective_to is null or v.effective_to >= :today)
				  and\s""" + CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL + """

				  and (lower(o.code) like :pattern escape '\\' or lower(o.standard_reference) like :pattern escape '\\'
				       or exists (select 1 from jsonb_each_text(o.description_i18n) d where lower(d.value) like :pattern escape '\\'))""");
		if (versionId != null) {
			sql.append(" and o.curriculum_version_id = :version");
		}
		if (subjectId != null) {
			sql.append(" and t.curriculum_subject_id = :subject");
		}
		if (levelId != null) {
			sql.append(" and t.academic_level_id = :level");
		}
		if (cursor != null) {
			sql.append(" and o.id > :after");
		}
		sql.append(" order by o.id limit :n");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString())
			.param("school", school.id())
			.param("today", Date.valueOf(today))
			.param("pattern", pattern)
			.param("n", size + 1);
		if (versionId != null) {
			spec = spec.param("version", versionId);
		}
		if (subjectId != null) {
			spec = spec.param("subject", subjectId);
		}
		if (levelId != null) {
			spec = spec.param("level", levelId);
		}
		if (cursor != null) {
			spec = spec.param("after", uuidOf(Cursors.decode(cursor, 1).getFirst()));
		}
		List<ObjectiveRef> rows = spec.query((rs, i) -> this.objectives.map(rs)).list();
		return CursorPage.fromOverfetch(rows, size, (o) -> Cursors.encode(o.id().toString()));
	}

	private static final String PLATFORM_VERSION_SELECT = """
			select v.id, v.name, v.version_label, v.effective_from, v.effective_to, v.status, v.source, v.owner, v.license,
			       v.version as row_version, v.activated_at, v.retired_at,
			       es.id as system_id, es.code as system_code, es.name as system_name, es.country_code as system_country,
			       (select count(*) from academic_levels x where x.curriculum_version_id = v.id) as levels,
			       (select count(*) from curriculum_subjects x where x.curriculum_version_id = v.id) as subjects,
			       (select count(*) from curriculum_topics x where x.curriculum_version_id = v.id) as topics,
			       (select count(*) from learning_objectives x where x.curriculum_version_id = v.id) as objectives
			from curriculum_versions v join education_systems es on es.id = v.education_system_id""";

	private static PlatformVersionView platformVersion(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new PlatformVersionView(Rows.uuid(rs, "id"), system(rs), rs.getString("name"), rs.getString("version_label"),
				Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"), rs.getString("status"), rs.getString("source"),
				rs.getString("owner"), rs.getString("license"), rs.getLong("levels"), rs.getLong("subjects"), rs.getLong("topics"),
				rs.getLong("objectives"), rs.getInt("row_version"), Rows.instant(rs, "activated_at"), Rows.instant(rs, "retired_at"));
	}

	/** One version whatever its status (platform.curriculum.manage); 404 curriculum.version_not_found. */
	public PlatformVersionView platformVersion(UUID versionId) {
		return this.jdbc.sql(PLATFORM_VERSION_SELECT + " where v.id = :id")
			.param("id", versionId)
			.query((rs, i) -> platformVersion(rs))
			.optional()
			.orElseThrow(() -> ApiException.notFound("curriculum.version_not_found"));
	}

	/** Every version whatever its status (platform.curriculum.manage), newest first. */
	public CursorPage<PlatformVersionView> platformVersions(UUID educationSystemId, String status, String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		if (status != null && !List.of("DRAFT", "ACTIVE", "RETIRED").contains(status)) {
			throw ApiException.badRequest("curriculum.status_invalid");
		}
		StringBuilder sql = new StringBuilder(PLATFORM_VERSION_SELECT + " where true");
		if (educationSystemId != null) {
			sql.append(" and v.education_system_id = :system");
		}
		if (status != null) {
			sql.append(" and v.status = :status");
		}
		if (cursor != null) {
			sql.append(" and v.id < :after");
		}
		sql.append(" order by v.id desc limit :n");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString()).param("n", size + 1);
		if (educationSystemId != null) {
			spec = spec.param("system", educationSystemId);
		}
		if (status != null) {
			spec = spec.param("status", status);
		}
		if (cursor != null) {
			spec = spec.param("after", uuidOf(Cursors.decode(cursor, 1).getFirst()));
		}
		List<PlatformVersionView> rows = spec.query((rs, i) -> platformVersion(rs)).list();
		return CursorPage.fromOverfetch(rows, size, (v) -> Cursors.encode(v.id().toString()));
	}

	private static EducationSystemView system(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new EducationSystemView(Rows.uuid(rs, "system_id"), rs.getString("system_code"), rs.getString("system_name"),
				rs.getString("system_country"));
	}

	private static int intOf(String value) {
		try {
			return Integer.parseInt(value);
		}
		catch (NumberFormatException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private static UUID uuidOf(String value) {
		try {
			return UUID.fromString(value);
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
