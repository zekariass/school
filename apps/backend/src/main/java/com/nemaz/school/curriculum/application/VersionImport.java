package com.nemaz.school.curriculum.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.application.EditorModels.ImportProblem;
import com.nemaz.school.curriculum.application.EditorModels.ImportReport;
import com.nemaz.school.curriculum.application.EditorModels.ImportRun;
import com.nemaz.school.curriculum.application.EditorModels.ImportTally;
import com.nemaz.school.curriculum.domain.CsvReader;
import com.nemaz.school.curriculum.domain.ImportPlanner;
import com.nemaz.school.curriculum.domain.ImportRows.Action;
import com.nemaz.school.curriculum.domain.ImportRows.Counts;
import com.nemaz.school.curriculum.domain.ImportRows.Existing;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingLevel;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingObjective;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingSubject;
import com.nemaz.school.curriculum.domain.ImportRows.ExistingTopic;
import com.nemaz.school.curriculum.domain.ImportRows.ParsedFile;
import com.nemaz.school.curriculum.domain.ImportRows.Plan;
import com.nemaz.school.curriculum.domain.ImportRows.RowProblem;
import com.nemaz.school.curriculum.domain.ImportRows.Tally;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The CSV import of a curriculum version (M16b; the format is {@link CsvReader}'s). A <b>dry run</b> reads and checks the whole file
 * and says what a commit would create, update and leave alone, writing nothing; a <b>commit</b> does the same check and, only when
 * not one row has a problem, writes everything in one transaction. The import is idempotent by code: the same file again changes
 * nothing (every row "unchanged"); a row whose code the version already holds updates it; nothing absent from the file is deleted.
 * Only a DRAFT version takes an import (the content of an ACTIVE one is immutable). Provenance (source, owner, licence) is a
 * property of the version; every commit also records the file's SHA-256 and the counts (never the file). Nothing is seeded from here:
 * the files are the platform administrators' own.
 */
@Service
public class VersionImport {

	/** The most bytes a file may have (a national curriculum is far smaller). */
	public static final int MAX_BYTES = 10 * 1024 * 1024;

	private static final int BATCH_SIZE = 500;

	private final JdbcClient jdbc;

	private final JdbcTemplate template;

	private final CurriculumEditor versions;

	private final LabelRules labels;

	private final ObjectiveRows objectiveRows;

	private final AuditLog audit;

	private final JsonMapper json;

	private final MessageSource messages;

	VersionImport(JdbcClient jdbc, JdbcTemplate template, CurriculumEditor versions, LabelRules labels, ObjectiveRows objectiveRows,
			AuditLog audit, JsonMapper json, MessageSource messages) {
		this.jdbc = jdbc;
		this.template = template;
		this.versions = versions;
		this.labels = labels;
		this.objectiveRows = objectiveRows;
		this.audit = audit;
		this.json = json;
		this.messages = messages;
	}

	@Transactional
	public ImportReport run(UUID versionId, byte[] file, boolean dryRun) {
		if (file == null || file.length == 0) {
			throw ApiException.badRequest("curriculum.import_empty");
		}
		if (file.length > MAX_BYTES) {
			throw ApiException.badRequest("curriculum.import_too_large", MAX_BYTES / (1024 * 1024));
		}
		this.versions.lockDraft(versionId);
		String sha = sha256(file);
		ParsedFile parsed = CsvReader.parse(file, this.labels::knownLanguage);
		if (parsed.problemCount() > 0) {
			return report(dryRun, false, sha, parsed.rows().size(), null, parsed.problems(), parsed.problemCount());
		}
		ImportPlanner.Result result = ImportPlanner.plan(parsed.rows(), existing(versionId), com.nemaz.school.common.id.Ids::newId);
		if (result.plan() == null) {
			return report(dryRun, false, sha, parsed.rows().size(), null, result.problems(), result.problemCount());
		}
		Counts counts = result.plan().counts();
		if (!dryRun) {
			write(versionId, result.plan());
			this.jdbc.sql("""
					insert into curriculum_import_runs (curriculum_version_id, file_sha256, row_count, counts, imported_by)
					values (:v, :sha, :rows, cast(:counts as jsonb), :by)""")
				.param("v", versionId)
				.param("sha", sha)
				.param("rows", parsed.rows().size())
				.param("counts", this.json.writeValueAsString(countsMap(counts)))
				.param("by", CurrentUser.currentId())
				.update();
			this.audit.record(AuditEntry.of("curriculum.import.commit", AuditOutcome.SUCCESS)
				.target("curriculum_version", versionId)
				.metadata("fileSha256", sha)
				.metadata("rows", parsed.rows().size())
				.metadata("created", counts.levels().created() + counts.subjects().created() + counts.topics().created()
						+ counts.objectives().created())
				.metadata("updated", counts.levels().updated() + counts.subjects().updated() + counts.topics().updated()
						+ counts.objectives().updated()));
		}
		return report(dryRun, !dryRun, sha, parsed.rows().size(), counts, List.of(), 0);
	}

	/** The committed imports of a version, newest first (at most 50). */
	@Transactional(readOnly = true)
	public List<ImportRun> runs(UUID versionId) {
		if (!this.jdbc.sql("select exists (select 1 from curriculum_versions where id = :v)")
			.param("v", versionId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.notFound("curriculum.version_not_found");
		}
		return this.jdbc.sql("""
				select id, created_at, imported_by, file_sha256, row_count, counts::text as counts from curriculum_import_runs
				where curriculum_version_id = :v order by created_at desc, id desc limit 50""")
			.param("v", versionId)
			.query((rs, i) -> new ImportRun(Rows.uuid(rs, "id"), Rows.instant(rs, "created_at"), Rows.uuid(rs, "imported_by"),
					rs.getString("file_sha256"), rs.getInt("row_count"), readCounts(rs.getString("counts"))))
			.list();
	}

	private Map<String, ImportTally> readCounts(String text) {
		Map<String, ImportTally> counts = new LinkedHashMap<>();
		this.json.readTree(text).properties().forEach((e) -> counts.put(e.getKey(),
				new ImportTally(e.getValue().path("created").asInt(), e.getValue().path("updated").asInt(), e.getValue().path("unchanged").asInt())));
		return counts;
	}

	private static Map<String, Tally> countsMap(Counts c) {
		Map<String, Tally> map = new LinkedHashMap<>();
		map.put("levels", c.levels());
		map.put("subjects", c.subjects());
		map.put("topics", c.topics());
		map.put("objectives", c.objectives());
		return map;
	}

	private ImportReport report(boolean dryRun, boolean committed, String sha, int rows, Counts counts, List<RowProblem> problems,
			int problemCount) {
		Locale locale = LocaleContextHolder.getLocale();
		List<ImportProblem> rendered = problems.stream()
			.map((p) -> new ImportProblem(p.line(), p.column(), p.code(),
					this.messages.getMessage("curriculum.import.row." + p.code(), p.args().toArray(), p.code(), locale)))
			.toList();
		Tally none = new Tally(0, 0, 0);
		Counts c = (counts != null) ? counts : new Counts(none, none, none, none);
		return new ImportReport(dryRun, committed, sha, rows, tally(c.levels()), tally(c.subjects()), tally(c.topics()), tally(c.objectives()),
				problemCount, rendered);
	}

	private static ImportTally tally(Tally t) {
		return new ImportTally(t.created(), t.updated(), t.unchanged());
	}

	private Existing existing(UUID versionId) {
		List<ExistingLevel> levels = this.jdbc.sql("""
				select id, code, name_i18n::text as labels, sequence, typical_age_min, typical_age_max from academic_levels
				where curriculum_version_id = :v""")
			.param("v", versionId)
			.query((rs, i) -> new ExistingLevel(Rows.uuid(rs, "id"), rs.getString("code"), this.objectiveRows.labels(rs.getString("labels")),
					rs.getInt("sequence"), Rows.integer(rs, "typical_age_min"), Rows.integer(rs, "typical_age_max")))
			.list();
		List<ExistingSubject> subjects = this.jdbc.sql("select id, code, name_i18n::text as labels from curriculum_subjects where curriculum_version_id = :v")
			.param("v", versionId)
			.query((rs, i) -> new ExistingSubject(Rows.uuid(rs, "id"), rs.getString("code"), this.objectiveRows.labels(rs.getString("labels"))))
			.list();
		List<ExistingTopic> topics = this.jdbc.sql("""
				select id, code, curriculum_subject_id, academic_level_id, parent_topic_id, title_i18n::text as labels, sequence
				from curriculum_topics where curriculum_version_id = :v""")
			.param("v", versionId)
			.query((rs, i) -> new ExistingTopic(Rows.uuid(rs, "id"), rs.getString("code"), Rows.uuid(rs, "curriculum_subject_id"),
					Rows.uuid(rs, "academic_level_id"), Rows.uuid(rs, "parent_topic_id"), this.objectiveRows.labels(rs.getString("labels")),
					rs.getInt("sequence")))
			.list();
		List<ExistingObjective> objectives = this.jdbc.sql("""
				select id, code, curriculum_topic_id, description_i18n::text as labels, objective_type, standard_reference, sequence
				from learning_objectives where curriculum_version_id = :v""")
			.param("v", versionId)
			.query((rs, i) -> new ExistingObjective(Rows.uuid(rs, "id"), rs.getString("code"), Rows.uuid(rs, "curriculum_topic_id"),
					this.objectiveRows.labels(rs.getString("labels")), rs.getString("objective_type"), rs.getString("standard_reference"),
					rs.getInt("sequence")))
			.list();
		return new Existing(levels, subjects, topics, objectives);
	}

	private void write(UUID versionId, Plan plan) {
		List<Object[]> insert = new ArrayList<>();
		List<Object[]> update = new ArrayList<>();
		plan.levels().forEach((op) -> {
			var r = op.row();
			switch (op.action()) {
				case CREATE -> insert.add(new Object[] { op.id(), versionId, r.code(), json(r.labels()), r.sequence(), r.ageMin(), r.ageMax() });
				case UPDATE -> update.add(new Object[] { json(r.labels()), r.sequence(), r.ageMin(), r.ageMax(), op.id() });
				case UNCHANGED -> {
				}
			}
		});
		batch("""
				insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence, typical_age_min, typical_age_max)
				values (?, ?, ?, cast(? as jsonb), ?, ?, ?)""", insert);
		batch("""
				update academic_levels set name_i18n = cast(? as jsonb), sequence = ?, typical_age_min = ?, typical_age_max = ?,
				       updated_at = now(), version = version + 1 where id = ?""", update);
		insert.clear();
		update.clear();

		plan.subjects().forEach((op) -> {
			switch (op.action()) {
				case CREATE -> insert.add(new Object[] { op.id(), versionId, op.row().code(), json(op.row().labels()) });
				case UPDATE -> update.add(new Object[] { json(op.row().labels()), op.id() });
				case UNCHANGED -> {
				}
			}
		});
		batch("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, ?, cast(? as jsonb))", insert);
		batch("update curriculum_subjects set name_i18n = cast(? as jsonb), updated_at = now(), version = version + 1 where id = ?", update);
		insert.clear();
		update.clear();

		plan.topics().forEach((op) -> {
			switch (op.action()) {
				case CREATE -> insert.add(new Object[] { op.id(), versionId, op.subjectId(), op.levelId(), op.parentId(), op.row().code(),
						json(op.row().labels()), op.sequence() });
				case UPDATE -> update.add(new Object[] { op.parentId(), json(op.row().labels()), op.sequence(), op.id() });
				case UNCHANGED -> {
				}
			}
		});
		// parents first: the plan is ordered by depth, so a child's parent row exists when the child is inserted
		batch("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, parent_topic_id, code,
				                               title_i18n, sequence)
				values (?, ?, ?, ?, ?, ?, cast(? as jsonb), ?)""", insert);
		batch("""
				update curriculum_topics set parent_topic_id = ?, title_i18n = cast(? as jsonb), sequence = ?, updated_at = now(),
				       version = version + 1 where id = ?""", update);
		insert.clear();
		update.clear();

		plan.objectives().forEach((op) -> {
			var r = op.row();
			switch (op.action()) {
				case CREATE -> insert.add(new Object[] { op.id(), versionId, op.topicId(), r.code(), json(r.labels()), r.objectiveType(),
						r.standardReference(), op.sequence() });
				case UPDATE -> update.add(new Object[] { op.topicId(), json(r.labels()), r.objectiveType(), r.standardReference(), op.sequence(),
						op.id() });
				case UNCHANGED -> {
				}
			}
		});
		batch("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, objective_type,
				                                 standard_reference, sequence)
				values (?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)""", insert);
		batch("""
				update learning_objectives set curriculum_topic_id = ?, description_i18n = cast(? as jsonb), objective_type = ?,
				       standard_reference = ?, sequence = ?, updated_at = now(), version = version + 1 where id = ?""", update);
	}

	private void batch(String sql, List<Object[]> rows) {
		if (rows.isEmpty()) {
			return;
		}
		for (int from = 0; from < rows.size(); from += BATCH_SIZE) {
			this.template.batchUpdate(sql, rows.subList(from, Math.min(rows.size(), from + BATCH_SIZE)));
		}
	}

	private String json(Map<String, String> labels) {
		return this.labels.toJson(labels);
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** The text of an import file is plain UTF-8 (convenience for tests and callers that hold a string). */
	public static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
