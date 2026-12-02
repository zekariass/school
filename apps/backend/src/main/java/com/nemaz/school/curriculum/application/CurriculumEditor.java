package com.nemaz.school.curriculum.application;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.curriculum.application.CurriculumModels.PlatformVersionView;
import com.nemaz.school.curriculum.application.EditorModels.CloneVersion;
import com.nemaz.school.curriculum.application.EditorModels.CreateSystem;
import com.nemaz.school.curriculum.application.EditorModels.CreateVersion;
import com.nemaz.school.curriculum.application.EditorModels.RetireVersion;
import com.nemaz.school.curriculum.application.EditorModels.SystemDetail;
import com.nemaz.school.curriculum.application.EditorModels.UpdateSystem;
import com.nemaz.school.curriculum.application.EditorModels.UpdateVersion;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The platform's editor of education systems and curriculum versions (M16b, permission {@code platform.curriculum.manage}, checked
 * by the controller).
 * <p>
 * <b>The life of a version:</b> DRAFT (everything editable, nothing is visible to a school) to ACTIVE (schools may adopt it and
 * tag against it) to RETIRED (kept for the historical alignment of tags, evidence and mastery). <b>An ACTIVE or RETIRED version's
 * content is immutable</b>: levels, subjects, topics and objectives change only in a DRAFT, so a tag, a piece of evidence or a
 * mastery decision always means what it meant when it was made; a syllabus changes by cloning the version into a new DRAFT
 * ({@link #cloneVersion}), editing that and activating it. Of an ACTIVE version only the description, the provenance (source,
 * owner, licence) and the end of its effective window may still change.
 */
@Service
public class CurriculumEditor {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final Clock clock;

	private final CurriculumBrowser browser;

	CurriculumEditor(JdbcClient jdbc, AuditLog audit, Clock clock, CurriculumBrowser browser) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.clock = clock;
		this.browser = browser;
	}

	// ---- education systems -----------------------------------------------------------------------------------------

	private static final String SYSTEM_SELECT = """
			select es.id, es.code, es.name, es.description, es.country_code, es.is_active, es.version,
			       (select count(*) from curriculum_versions v where v.education_system_id = es.id) as versions
			from education_systems es""";

	@Transactional(readOnly = true)
	public CursorPage<SystemDetail> systems(String cursor, Integer limit) {
		int size = Cursors.clampLimit(limit);
		String sql = SYSTEM_SELECT + ((cursor != null) ? " where es.id < :after" : "") + " order by es.id desc limit :n";
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql).param("n", size + 1);
		if (cursor != null) {
			try {
				spec = spec.param("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		return CursorPage.fromOverfetch(spec.query((rs, i) -> system(rs)).list(), size, (s) -> Cursors.encode(s.id().toString()));
	}

	private SystemDetail loadSystem(UUID id) {
		return this.jdbc.sql(SYSTEM_SELECT + " where es.id = :id")
			.param("id", id)
			.query((rs, i) -> system(rs))
			.optional()
			.orElseThrow(() -> ApiException.notFound("curriculum.system_not_found"));
	}

	private static SystemDetail system(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new SystemDetail(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("description"),
				rs.getString("country_code"), rs.getBoolean("is_active"), rs.getLong("versions"), rs.getInt("version"));
	}

	@Transactional
	public SystemDetail createSystem(CreateSystem r) {
		String country = r.countryCode();
		if (country != null && !exists("select exists (select 1 from countries where code = :v)", country)) {
			throw ApiException.unprocessable("curriculum.country_unknown");
		}
		if (exists("select exists (select 1 from education_systems where code = :v)", r.code())) {
			throw ApiException.conflict("curriculum.system_code_taken");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("insert into education_systems (id, country_code, code, name, description) values (:id, :country, :code, :name, :description)")
			.param("id", id)
			.param("country", country)
			.param("code", r.code())
			.param("name", r.name().strip())
			.param("description", blankToNull(r.description()))
			.update();
		this.audit.record(AuditEntry.of("curriculum.system.create", AuditOutcome.SUCCESS)
			.target("education_system", id)
			.metadata("code", r.code()));
		return loadSystem(id);
	}

	@Transactional
	public SystemDetail updateSystem(UUID id, UpdateSystem r) {
		SystemDetail current = lockSystem(id);
		if (r.expectedVersion() != null && r.expectedVersion() != current.rowVersion()) {
			throw ApiException.conflict("curriculum.version_conflict");
		}
		UpdateSet update = new UpdateSet("education_systems");
		if (r.name() != null) {
			update.set("name", r.name().strip());
		}
		if (r.description() != null) {
			update.set("description", blankToNull(r.description()));
		}
		if (r.active() != null) {
			update.set("is_active", r.active());
		}
		if (!update.isEmpty()) {
			update.run(this.jdbc, id, true);
			this.audit.record(AuditEntry.of("curriculum.system.update", AuditOutcome.SUCCESS).target("education_system", id));
		}
		return loadSystem(id);
	}

	private SystemDetail lockSystem(UUID id) {
		if (!exists("select exists (select 1 from education_systems where id = :v)", id)) {
			throw ApiException.notFound("curriculum.system_not_found");
		}
		this.jdbc.sql("select id from education_systems where id = :id for update").param("id", id).query(UUID.class).single();
		return loadSystem(id);
	}

	// ---- versions --------------------------------------------------------------------------------------------------

	/** What the lifecycle rules need to know about a version (read under {@code for update}). */
	record VersionRow(UUID id, UUID systemId, String status, LocalDate effectiveFrom, LocalDate effectiveTo, int rowVersion) {
	}

	VersionRow lock(UUID versionId) {
		return this.jdbc.sql("""
				select id, education_system_id, status, effective_from, effective_to, version from curriculum_versions
				where id = :id for update""")
			.param("id", versionId)
			.query((rs, i) -> new VersionRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "education_system_id"), rs.getString("status"),
					Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"), rs.getInt("version")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("curriculum.version_not_found"));
	}

	/** Locks the version and refuses (409 {@code curriculum.version_not_editable}) unless it is a DRAFT: the one gate of content edits. */
	VersionRow lockDraft(UUID versionId) {
		VersionRow row = lock(versionId);
		if (!"DRAFT".equals(row.status())) {
			throw ApiException.conflict("curriculum.version_not_editable");
		}
		return row;
	}

	@Transactional
	public PlatformVersionView createVersion(CreateVersion r) {
		boolean found = exists("select exists (select 1 from education_systems where id = :v)", r.educationSystemId());
		if (!found) {
			throw ApiException.notFound("curriculum.system_not_found");
		}
		if (!exists("select exists (select 1 from education_systems where id = :v and is_active)", r.educationSystemId())) {
			throw ApiException.unprocessable("curriculum.system_inactive");
		}
		checkDates(r.effectiveFrom(), r.effectiveTo());
		requireFreeLabel(r.educationSystemId(), r.versionLabel().strip(), null);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, effective_to, status,
				                                 source, owner, license)
				values (:id, :system, :name, :label, :from, :to, 'DRAFT', :source, :owner, :license)""")
			.param("id", id)
			.param("system", r.educationSystemId())
			.param("name", r.name().strip())
			.param("label", r.versionLabel().strip())
			.param("from", Date.valueOf(r.effectiveFrom()))
			.param("to", (r.effectiveTo() == null) ? null : Date.valueOf(r.effectiveTo()))
			.param("source", blankToNull(r.source()))
			.param("owner", blankToNull(r.owner()))
			.param("license", blankToNull(r.license()))
			.update();
		this.audit.record(AuditEntry.of("curriculum.version.create", AuditOutcome.SUCCESS)
			.target("curriculum_version", id)
			.metadata("educationSystemId", r.educationSystemId().toString()));
		return this.browser.platformVersion(id);
	}

	@Transactional
	public PlatformVersionView updateVersion(UUID id, UpdateVersion r) {
		VersionRow v = lock(id);
		if ("RETIRED".equals(v.status())) {
			throw ApiException.conflict("curriculum.version_not_editable");
		}
		if (r.expectedVersion() != null && r.expectedVersion() != v.rowVersion()) {
			throw ApiException.conflict("curriculum.version_conflict");
		}
		boolean draft = "DRAFT".equals(v.status());
		boolean fixed = (r.versionLabel() != null && !draft) || (r.effectiveFrom() != null && !draft && !r.effectiveFrom().equals(v.effectiveFrom()));
		if (fixed) {
			// an ACTIVE version's label and start date are part of what tags, evidence and adoptions mean
			throw ApiException.conflict("curriculum.version_not_editable");
		}
		LocalDate from = (r.effectiveFrom() != null) ? r.effectiveFrom() : v.effectiveFrom();
		LocalDate to = Boolean.TRUE.equals(r.openEnded()) ? null : (r.effectiveTo() != null) ? r.effectiveTo() : v.effectiveTo();
		checkDates(from, to);
		UpdateSet update = new UpdateSet("curriculum_versions");
		if (r.name() != null) {
			update.set("name", r.name().strip());
		}
		if (r.versionLabel() != null) {
			String label = r.versionLabel().strip();
			requireFreeLabel(v.systemId(), label, v.id());
			update.set("version_label", label);
		}
		if (r.effectiveFrom() != null) {
			update.set("effective_from", Date.valueOf(from));
		}
		if (r.effectiveTo() != null || Boolean.TRUE.equals(r.openEnded())) {
			if (to == null) {
				update.setNull("effective_to");
			}
			else {
				update.set("effective_to", Date.valueOf(to));
			}
		}
		if (r.source() != null) {
			update.set("source", blankToNull(r.source()));
		}
		if (r.owner() != null) {
			update.set("owner", blankToNull(r.owner()));
		}
		if (r.license() != null) {
			update.set("license", blankToNull(r.license()));
		}
		if (!update.isEmpty()) {
			update.run(this.jdbc, id, true);
			this.audit.record(AuditEntry.of("curriculum.version.update", AuditOutcome.SUCCESS)
				.target("curriculum_version", id)
				.metadata("status", v.status()));
		}
		return this.browser.platformVersion(id);
	}

	@Transactional
	public PlatformVersionView activate(UUID id) {
		VersionRow v = lock(id);
		if (!"DRAFT".equals(v.status())) {
			throw ApiException.conflict("curriculum.version_not_draft");
		}
		boolean complete = this.jdbc.sql("""
				select exists (select 1 from academic_levels where curriculum_version_id = :v)
				   and exists (select 1 from curriculum_subjects where curriculum_version_id = :v)
				   and exists (select 1 from learning_objectives where curriculum_version_id = :v)""")
			.param("v", id)
			.query(Boolean.class)
			.single();
		if (!complete) {
			throw ApiException.unprocessable("curriculum.version_empty");
		}
		this.jdbc.sql("update curriculum_versions set status = 'ACTIVE', activated_at = now(), updated_at = now(), version = version + 1 where id = :id")
			.param("id", id)
			.update();
		this.audit.record(AuditEntry.of("curriculum.version.activate", AuditOutcome.SUCCESS).target("curriculum_version", id));
		return this.browser.platformVersion(id);
	}

	@Transactional
	public PlatformVersionView retire(UUID id, RetireVersion r) {
		VersionRow v = lock(id);
		if (!"ACTIVE".equals(v.status())) {
			throw ApiException.conflict("curriculum.version_not_active");
		}
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
		LocalDate end;
		if (r != null && r.effectiveTo() != null) {
			end = r.effectiveTo();
			checkDates(v.effectiveFrom(), end);
		}
		else {
			LocalDate open = (v.effectiveTo() != null && v.effectiveTo().isBefore(today)) ? v.effectiveTo() : today;
			end = open.isBefore(v.effectiveFrom()) ? v.effectiveFrom() : open;
		}
		this.jdbc.sql("""
				update curriculum_versions set status = 'RETIRED', effective_to = :to, retired_at = now(), updated_at = now(),
				       version = version + 1 where id = :id""")
			.param("id", id)
			.param("to", Date.valueOf(end))
			.update();
		this.audit.record(AuditEntry.of("curriculum.version.retire", AuditOutcome.SUCCESS).target("curriculum_version", id));
		return this.browser.platformVersion(id);
	}

	/** Deletes a DRAFT with its content (an ACTIVE or RETIRED version is never deleted: something may refer to it). */
	@Transactional
	public void deleteVersion(UUID id) {
		lockDraft(id);
		try {
			for (String table : new String[] { "learning_objectives", "curriculum_topics", "curriculum_subjects", "academic_levels",
					"curriculum_import_runs" }) {
				this.jdbc.sql("delete from " + table + " where curriculum_version_id = :v").param("v", id).update();
			}
			this.jdbc.sql("delete from curriculum_versions where id = :id").param("id", id).update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("curriculum.in_use");
		}
		this.audit.record(AuditEntry.of("curriculum.version.delete", AuditOutcome.SUCCESS).target("curriculum_version", id));
	}

	/**
	 * A new DRAFT holding a copy of every level, subject, topic and objective of {@code sourceId} (any status), with new ids: how
	 * a syllabus changes without touching what tags, evidence and mastery point at.
	 */
	@Transactional
	public PlatformVersionView cloneVersion(UUID sourceId, CloneVersion r) {
		VersionRow source = this.jdbc.sql("select id, education_system_id from curriculum_versions where id = :id")
			.param("id", sourceId)
			.query((rs, i) -> new VersionRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "education_system_id"), null, null, null, 0))
			.optional()
			.orElseThrow(() -> ApiException.notFound("curriculum.version_not_found"));
		checkDates(r.effectiveFrom(), r.effectiveTo());
		String label = r.versionLabel().strip();
		requireFreeLabel(source.systemId(), label, null);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, effective_to, status,
				                                 source, owner, license)
				select :id, education_system_id, coalesce(:name, name), :label, :from, :to, 'DRAFT', source, owner, license
				from curriculum_versions where id = :source""")
			.param("id", id)
			.param("name", (r.name() == null || r.name().isBlank()) ? null : r.name().strip())
			.param("label", label)
			.param("from", Date.valueOf(r.effectiveFrom()))
			.param("to", (r.effectiveTo() == null) ? null : Date.valueOf(r.effectiveTo()))
			.param("source", sourceId)
			.update();
		for (String kind : new String[] { "levels:academic_levels", "subjects:curriculum_subjects", "topics:curriculum_topics" }) {
			String[] parts = kind.split(":");
			this.jdbc.sql("create temporary table clone_" + parts[0] + " on commit drop as select id as old_id, uuidv7() as new_id from "
					+ parts[1] + " where curriculum_version_id = :source")
				.param("source", sourceId)
				.update();
		}
		this.jdbc.sql("""
				insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence, typical_age_min, typical_age_max)
				select m.new_id, :v, l.code, l.name_i18n, l.sequence, l.typical_age_min, l.typical_age_max
				from academic_levels l join clone_levels m on m.old_id = l.id""").param("v", id).update();
		this.jdbc.sql("""
				insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n)
				select m.new_id, :v, s.code, s.name_i18n from curriculum_subjects s join clone_subjects m on m.old_id = s.id""")
			.param("v", id)
			.update();
		this.jdbc.sql("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, parent_topic_id, code,
				                               title_i18n, sequence)
				select m.new_id, :v, sm.new_id, lm.new_id, null, t.code, t.title_i18n, t.sequence
				from curriculum_topics t join clone_topics m on m.old_id = t.id
				join clone_subjects sm on sm.old_id = t.curriculum_subject_id join clone_levels lm on lm.old_id = t.academic_level_id""")
			.param("v", id)
			.update();
		this.jdbc.sql("""
				update curriculum_topics n set parent_topic_id = pm.new_id
				from clone_topics m join curriculum_topics o on o.id = m.old_id join clone_topics pm on pm.old_id = o.parent_topic_id
				where n.id = m.new_id""").update();
		this.jdbc.sql("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, objective_type,
				                                 standard_reference, sequence)
				select uuidv7(), :v, tm.new_id, o.code, o.description_i18n, o.objective_type, o.standard_reference, o.sequence
				from learning_objectives o join clone_topics tm on tm.old_id = o.curriculum_topic_id
				where o.curriculum_version_id = :source""")
			.param("v", id)
			.param("source", sourceId)
			.update();
		this.audit.record(AuditEntry.of("curriculum.version.clone", AuditOutcome.SUCCESS)
			.target("curriculum_version", id)
			.metadata("sourceVersionId", sourceId.toString()));
		return this.browser.platformVersion(id);
	}

	// ---- helpers ---------------------------------------------------------------------------------------------------

	private void requireFreeLabel(UUID systemId, String label, UUID except) {
		boolean taken = this.jdbc.sql("""
				select exists (select 1 from curriculum_versions where education_system_id = :system and version_label = :label
				               and (cast(:except as uuid) is null or id <> :except))""")
			.param("system", systemId)
			.param("label", label)
			.param("except", except)
			.query(Boolean.class)
			.single();
		if (taken) {
			throw ApiException.conflict("curriculum.version_label_taken");
		}
	}

	private static void checkDates(LocalDate from, LocalDate to) {
		if (from == null || (to != null && to.isBefore(from))) {
			throw ApiException.unprocessable("curriculum.dates_invalid");
		}
	}

	private boolean exists(String sql, Object value) {
		return this.jdbc.sql(sql).param("v", value).query(Boolean.class).single();
	}

	static String blankToNull(String value) {
		return (value == null || value.isBlank()) ? null : value.strip();
	}

}
