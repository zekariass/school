package com.nemaz.school.curriculum.application;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.curriculum.EvidenceRecord;
import com.nemaz.school.curriculum.LearningEvidence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The write port of {@code learning_evidence} (spec section 127: evidence is not mastery, and is never shown to classmates).
 * It validates everything before writing, writes one row per (student, objective, source) and is silent, not failing, while a
 * school has the feature off, so a listener of a later module can call it unconditionally.
 */
@Service
class EvidenceService implements LearningEvidence {

	private final JdbcClient jdbc;

	private final CurriculumSettings settings;

	private final AuditLog audit;

	EvidenceService(JdbcClient jdbc, CurriculumSettings settings, AuditLog audit) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.audit = audit;
	}

	@Override
	@Transactional
	public Optional<UUID> recordEvidence(EvidenceRecord e) {
		if (e == null || e.studentId() == null || e.schoolId() == null || e.objectiveId() == null || e.source() == null
				|| e.sourceId() == null || e.observedAt() == null) {
			throw new IllegalArgumentException("An evidence record needs a student, school, objective, source and time");
		}
		BigDecimal score = e.scoreNormalized();
		if (score != null && (score.signum() < 0 || score.compareTo(BigDecimal.ONE) > 0)) {
			throw ApiException.unprocessable("curriculum.evidence_score_invalid");
		}
		if (!this.settings.featureEnabled(e.schoolId())) {
			return Optional.empty();
		}
		boolean inSchool = this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student)")
			.param("school", e.schoolId())
			.param("student", e.studentId())
			.query(Boolean.class)
			.single();
		if (!inSchool) {
			throw ApiException.unprocessable("curriculum.evidence_student_not_in_school");
		}
		// any objective that is or was in force: a draft is not curriculum yet
		boolean objective = this.jdbc.sql("""
				select exists (select 1 from learning_objectives o join curriculum_versions v on v.id = o.curriculum_version_id
				               where o.id = :objective and v.status in ('ACTIVE', 'RETIRED'))""")
			.param("objective", e.objectiveId())
			.query(Boolean.class)
			.single();
		if (!objective) {
			throw ApiException.unprocessable("curriculum.objective_unavailable");
		}
		UUID id = this.jdbc.sql("""
				insert into learning_evidence (student_id, learning_objective_id, school_id, source_type, source_id, score_normalized,
				                               observed_at, recorded_by)
				values (:student, :objective, :school, :source, :sourceId, :score, :observed, :by)
				on conflict (student_id, learning_objective_id, source_type, source_id) do update
				  set score_normalized = excluded.score_normalized, observed_at = excluded.observed_at,
				      recorded_by = excluded.recorded_by, school_id = excluded.school_id, updated_at = now()
				returning id""")
			.param("student", e.studentId())
			.param("objective", e.objectiveId())
			.param("school", e.schoolId())
			.param("source", e.source().name())
			.param("sourceId", e.sourceId())
			.param("score", score)
			.param("observed", Timestamp.from(e.observedAt()))
			.param("by", e.recordedBy())
			.query(UUID.class)
			.single();
		// ids and the kind of source only: never the score and never a name
		this.audit.record(AuditEntry.of("curriculum.evidence.record", AuditOutcome.SUCCESS)
			.target("learning_evidence", id)
			.school(e.schoolId())
			.metadata("sourceType", e.source().name()));
		return Optional.of(id);
	}

}
