package com.nemaz.school.curriculum.application;

import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.curriculum.application.EditorModels.CreateLevel;
import com.nemaz.school.curriculum.application.EditorModels.CreateObjective;
import com.nemaz.school.curriculum.application.EditorModels.CreateSubject;
import com.nemaz.school.curriculum.application.EditorModels.CreateTopic;
import com.nemaz.school.curriculum.application.EditorModels.UpdateLevel;
import com.nemaz.school.curriculum.application.EditorModels.UpdateObjective;
import com.nemaz.school.curriculum.application.EditorModels.UpdateSubject;
import com.nemaz.school.curriculum.application.EditorModels.UpdateTopic;
import com.nemaz.school.curriculum.domain.ImportPlanner;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Edits the content of a curriculum version: its levels, subjects, topics and objectives (M16b, {@code platform.curriculum.manage},
 * checked by the controller). <b>Only a DRAFT version can be edited</b> ({@link CurriculumEditor#lockDraft}: 409
 * {@code curriculum.version_not_editable} otherwise, the version row is locked for the change so an activation cannot interleave).
 * Codes name a row for the import and cannot change; a topic keeps its subject, level and parent for life (delete and add it
 * again to move it). Audit rows carry the kind of row and ids, never the text.
 */
@Service
public class ContentEditor {

	private static final int SEQUENCE_MAX = 32767;

	private final JdbcClient jdbc;

	private final CurriculumEditor versions;

	private final LabelRules labels;

	private final AuditLog audit;

	ContentEditor(JdbcClient jdbc, CurriculumEditor versions, LabelRules labels, AuditLog audit) {
		this.jdbc = jdbc;
		this.versions = versions;
		this.labels = labels;
		this.audit = audit;
	}

	// ---- levels ----------------------------------------------------------------------------------------------------

	@Transactional
	public UUID createLevel(UUID versionId, CreateLevel r) {
		this.versions.lockDraft(versionId);
		sequence(r.sequence());
		ages(r.typicalAgeMin(), r.typicalAgeMax());
		requireFreeCode("academic_levels", versionId, r.code(), null);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence, typical_age_min, typical_age_max)
				values (:id, :v, :code, cast(:name as jsonb), :sequence, :min, :max)""")
			.param("id", id)
			.param("v", versionId)
			.param("code", r.code())
			.param("name", this.labels.toJson(this.labels.clean(r.name(), LabelRules.NAME_MAX)))
			.param("sequence", r.sequence())
			.param("min", r.typicalAgeMin())
			.param("max", r.typicalAgeMax())
			.update();
		audit("create", "level", id, versionId);
		return id;
	}

	@Transactional
	public void updateLevel(UUID levelId, UpdateLevel r) {
		UUID version = versionOf("academic_levels", levelId, "curriculum.level_not_found");
		this.versions.lockDraft(version);
		UpdateSet update = new UpdateSet("academic_levels");
		if (r.name() != null) {
			update.setJson("name_i18n", this.labels.toJson(this.labels.clean(r.name(), LabelRules.NAME_MAX)));
		}
		if (r.sequence() != null) {
			sequence(r.sequence());
			update.set("sequence", r.sequence());
		}
		if (Boolean.TRUE.equals(r.clearAges())) {
			update.setNull("typical_age_min").setNull("typical_age_max");
		}
		else if (r.typicalAgeMin() != null || r.typicalAgeMax() != null) {
			Integer min = (r.typicalAgeMin() != null) ? r.typicalAgeMin() : currentAge(levelId, "typical_age_min");
			Integer max = (r.typicalAgeMax() != null) ? r.typicalAgeMax() : currentAge(levelId, "typical_age_max");
			ages(min, max);
			update.set("typical_age_min", min).set("typical_age_max", max);
		}
		apply(update, levelId, "level", version);
	}

	@Transactional
	public void deleteLevel(UUID levelId) {
		UUID version = versionOf("academic_levels", levelId, "curriculum.level_not_found");
		this.versions.lockDraft(version);
		delete("academic_levels", levelId);
		audit("delete", "level", levelId, version);
	}

	// ---- subjects --------------------------------------------------------------------------------------------------

	@Transactional
	public UUID createSubject(UUID versionId, CreateSubject r) {
		this.versions.lockDraft(versionId);
		requireFreeCode("curriculum_subjects", versionId, r.code(), null);
		UUID id = Ids.newId();
		this.jdbc.sql("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (:id, :v, :code, cast(:name as jsonb))")
			.param("id", id)
			.param("v", versionId)
			.param("code", r.code())
			.param("name", this.labels.toJson(this.labels.clean(r.name(), LabelRules.NAME_MAX)))
			.update();
		audit("create", "subject", id, versionId);
		return id;
	}

	@Transactional
	public void updateSubject(UUID subjectId, UpdateSubject r) {
		UUID version = versionOf("curriculum_subjects", subjectId, "curriculum.subject_not_found");
		this.versions.lockDraft(version);
		UpdateSet update = new UpdateSet("curriculum_subjects");
		if (r.name() != null) {
			update.setJson("name_i18n", this.labels.toJson(this.labels.clean(r.name(), LabelRules.NAME_MAX)));
		}
		apply(update, subjectId, "subject", version);
	}

	@Transactional
	public void deleteSubject(UUID subjectId) {
		UUID version = versionOf("curriculum_subjects", subjectId, "curriculum.subject_not_found");
		this.versions.lockDraft(version);
		delete("curriculum_subjects", subjectId);
		audit("delete", "subject", subjectId, version);
	}

	// ---- topics ----------------------------------------------------------------------------------------------------

	@Transactional
	public UUID createTopic(UUID versionId, CreateTopic r) {
		this.versions.lockDraft(versionId);
		sequence(r.sequence());
		requireIn("curriculum_subjects", r.subjectId(), versionId);
		requireIn("academic_levels", r.levelId(), versionId);
		if (r.parentTopicId() != null) {
			requireIn("curriculum_topics", r.parentTopicId(), versionId);
			boolean sameBranch = this.jdbc.sql("select exists (select 1 from curriculum_topics where id = :p and curriculum_subject_id = :s and academic_level_id = :l)")
				.param("p", r.parentTopicId())
				.param("s", r.subjectId())
				.param("l", r.levelId())
				.query(Boolean.class)
				.single();
			if (!sameBranch) {
				throw ApiException.unprocessable("curriculum.reference_invalid");
			}
			long depth = this.jdbc.sql("""
					with recursive chain (id, parent_topic_id, depth) as (
					  select id, parent_topic_id, 1 from curriculum_topics where id = :p
					  union all
					  select t.id, t.parent_topic_id, c.depth + 1 from curriculum_topics t join chain c on t.id = c.parent_topic_id
					  where c.depth < 50)
					select max(depth) from chain""")
				.param("p", r.parentTopicId())
				.query(Long.class)
				.single();
			if (depth + 1 > ImportPlanner.MAX_DEPTH) {
				throw ApiException.unprocessable("curriculum.hierarchy_too_deep", ImportPlanner.MAX_DEPTH);
			}
		}
		if (r.code() != null) {
			requireFreeCode("curriculum_topics", versionId, r.code(), null);
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, parent_topic_id, code,
				                               title_i18n, sequence)
				values (:id, :v, :subject, :level, :parent, :code, cast(:title as jsonb), :sequence)""")
			.param("id", id)
			.param("v", versionId)
			.param("subject", r.subjectId())
			.param("level", r.levelId())
			.param("parent", r.parentTopicId())
			.param("code", r.code())
			.param("title", this.labels.toJson(this.labels.clean(r.title(), LabelRules.TEXT_MAX)))
			.param("sequence", r.sequence())
			.update();
		audit("create", "topic", id, versionId);
		return id;
	}

	@Transactional
	public void updateTopic(UUID topicId, UpdateTopic r) {
		UUID version = versionOf("curriculum_topics", topicId, "curriculum.topic_not_found");
		this.versions.lockDraft(version);
		UpdateSet update = new UpdateSet("curriculum_topics");
		if (r.code() != null) {
			requireFreeCode("curriculum_topics", version, r.code(), topicId);
			update.set("code", r.code());
		}
		if (r.title() != null) {
			update.setJson("title_i18n", this.labels.toJson(this.labels.clean(r.title(), LabelRules.TEXT_MAX)));
		}
		if (r.sequence() != null) {
			sequence(r.sequence());
			update.set("sequence", r.sequence());
		}
		apply(update, topicId, "topic", version);
	}

	@Transactional
	public void deleteTopic(UUID topicId) {
		UUID version = versionOf("curriculum_topics", topicId, "curriculum.topic_not_found");
		this.versions.lockDraft(version);
		delete("curriculum_topics", topicId);
		audit("delete", "topic", topicId, version);
	}

	// ---- objectives ------------------------------------------------------------------------------------------------

	@Transactional
	public UUID createObjective(UUID versionId, CreateObjective r) {
		this.versions.lockDraft(versionId);
		sequence(r.sequence());
		requireIn("curriculum_topics", r.topicId(), versionId);
		if (r.code() != null) {
			requireFreeCode("learning_objectives", versionId, r.code(), null);
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, objective_type,
				                                 standard_reference, sequence)
				values (:id, :v, :topic, :code, cast(:description as jsonb), :type, :reference, :sequence)""")
			.param("id", id)
			.param("v", versionId)
			.param("topic", r.topicId())
			.param("code", r.code())
			.param("description", this.labels.toJson(this.labels.clean(r.description(), LabelRules.TEXT_MAX)))
			.param("type", (r.objectiveType() == null) ? "OBJECTIVE" : r.objectiveType())
			.param("reference", CurriculumEditor.blankToNull(r.standardReference()))
			.param("sequence", r.sequence())
			.update();
		audit("create", "objective", id, versionId);
		return id;
	}

	@Transactional
	public void updateObjective(UUID objectiveId, UpdateObjective r) {
		UUID version = versionOf("learning_objectives", objectiveId, "curriculum.objective_not_found");
		this.versions.lockDraft(version);
		UpdateSet update = new UpdateSet("learning_objectives");
		if (r.code() != null) {
			requireFreeCode("learning_objectives", version, r.code(), objectiveId);
			update.set("code", r.code());
		}
		if (r.description() != null) {
			update.setJson("description_i18n", this.labels.toJson(this.labels.clean(r.description(), LabelRules.TEXT_MAX)));
		}
		if (r.objectiveType() != null) {
			update.set("objective_type", r.objectiveType());
		}
		if (r.standardReference() != null) {
			update.set("standard_reference", CurriculumEditor.blankToNull(r.standardReference()));
		}
		if (r.sequence() != null) {
			sequence(r.sequence());
			update.set("sequence", r.sequence());
		}
		apply(update, objectiveId, "objective", version);
	}

	@Transactional
	public void deleteObjective(UUID objectiveId) {
		UUID version = versionOf("learning_objectives", objectiveId, "curriculum.objective_not_found");
		this.versions.lockDraft(version);
		delete("learning_objectives", objectiveId);
		audit("delete", "objective", objectiveId, version);
	}

	// ---- helpers ---------------------------------------------------------------------------------------------------

	/** The version of a content row, or 404 with the kind's code. {@code table} is one of this class's own constants. */
	private UUID versionOf(String table, UUID id, String notFound) {
		return this.jdbc.sql("select curriculum_version_id from " + table + " where id = :id")
			.param("id", id)
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.notFound(notFound));
	}

	private void requireIn(String table, UUID id, UUID versionId) {
		boolean in = this.jdbc.sql("select exists (select 1 from " + table + " where id = :id and curriculum_version_id = :v)")
			.param("id", id)
			.param("v", versionId)
			.query(Boolean.class)
			.single();
		if (!in) {
			throw ApiException.unprocessable("curriculum.reference_invalid");
		}
	}

	private void requireFreeCode(String table, UUID versionId, String code, UUID except) {
		boolean taken = this.jdbc.sql("select exists (select 1 from " + table
				+ " where curriculum_version_id = :v and code = :code and (cast(:except as uuid) is null or id <> :except))")
			.param("v", versionId)
			.param("code", code)
			.param("except", except)
			.query(Boolean.class)
			.single();
		if (taken) {
			throw ApiException.conflict("curriculum.code_taken");
		}
	}

	private Integer currentAge(UUID levelId, String column) {
		return this.jdbc.sql("select " + column + " from academic_levels where id = :id").param("id", levelId).query(Integer.class).optional().orElse(null);
	}

	private void apply(UpdateSet update, UUID id, String kind, UUID version) {
		if (update.isEmpty()) {
			return;
		}
		update.run(this.jdbc, id, true);
		audit("update", kind, id, version);
	}

	private void delete(String table, UUID id) {
		try {
			this.jdbc.sql("delete from " + table + " where id = :id").param("id", id).update();
		}
		catch (DataIntegrityViolationException ex) {
			// a level, subject or topic still used by a topic or an objective
			throw ApiException.conflict("curriculum.in_use");
		}
	}

	private void audit(String verb, String kind, UUID id, UUID versionId) {
		this.audit.record(AuditEntry.of("curriculum.content." + verb, AuditOutcome.SUCCESS)
			.target("curriculum_" + kind, id)
			.metadata("versionId", versionId.toString()));
	}

	private static void sequence(Integer value) {
		if (value == null || value < 0 || value > SEQUENCE_MAX) {
			throw ApiException.unprocessable("curriculum.sequence_invalid");
		}
	}

	private static void ages(Integer min, Integer max) {
		if ((min != null && (min < 0 || min > 30)) || (max != null && (max < 0 || max > 30)) || (min != null && max != null && min > max)) {
			throw ApiException.unprocessable("curriculum.age_invalid");
		}
	}

}
