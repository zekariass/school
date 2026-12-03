package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.curriculum.EvidenceRecord;
import com.nemaz.school.curriculum.EvidenceSource;
import com.nemaz.school.curriculum.LearningEvidence;
import com.nemaz.school.grading.GradesPublished;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The evidence feed (M18 step 5, spec section 127): when the results of an assessment tagged with learning objectives are
 * published, every published mark becomes one piece of {@link LearningEvidence} per objective: source ASSESSMENT_RESULT, the result
 * id as the source, the mark normalized to 0..1 and the teacher who graded it. <b>Evidence is not mastery</b>: a teacher decides
 * that (M16b), and nothing here reads evidence back.
 * <ul>
 * <li>Only marks count: an absent, excused or blank result has no score and feeds nothing.</li>
 * <li>Delivery is at least once and the port upserts on (student, objective, source, source id), so a repeat, or a re-published
 * corrected mark, leaves one row per student and objective.</li>
 * <li>The listener reads the marks from the results themselves (the event carries only ids and the objective ids) and
 * re-checks that they are still PUBLISHED; while the school's {@code curriculum} feature is off the port writes nothing.</li>
 * <li>Taking results back does not remove evidence (the port has no delete; a corrected mark replaces it on republication).</li>
 * </ul>
 */
@Component
class AssessmentEvidenceFeed {

	private final JdbcClient jdbc;

	private final LearningEvidence evidence;

	AssessmentEvidenceFeed(JdbcClient jdbc, LearningEvidence evidence) {
		this.jdbc = jdbc;
		this.evidence = evidence;
	}

	private record Mark(UUID resultId, UUID studentId, BigDecimal score, BigDecimal max, Instant gradedAt, UUID gradedBy) {
	}

	@ApplicationModuleListener
	void on(GradesPublished event) {
		if ((event.kind() != GradesPublished.Kind.ASSESSMENT && event.kind() != GradesPublished.Kind.MARKLIST_ASSESSMENT) || event.objectiveIds().isEmpty()) {
			return;
		}
		List<Mark> marks = this.jdbc.sql("""
				select r.id, r.student_id, r.score, a.max_score, r.graded_at, r.graded_by
				from assessment_results r
				join assessments a on a.id = r.assessment_id and a.school_id = r.school_id and a.status = 'PUBLISHED'
				join school_students ss on ss.student_id = r.student_id and ss.school_id = r.school_id
				where r.assessment_id = :id and r.status = 'PUBLISHED' and r.score is not null and a.max_score > 0
				order by r.id""")
			.param("id", event.assessmentId())
			.query((rs, i) -> new Mark(Rows.uuid(rs, "id"), Rows.uuid(rs, "student_id"), rs.getBigDecimal("score"), rs.getBigDecimal("max_score"),
					Rows.instant(rs, "graded_at"), Rows.uuid(rs, "graded_by")))
			.list();
		for (Mark m : marks) {
			BigDecimal normalized = m.score().divide(m.max(), 4, RoundingMode.HALF_UP).min(BigDecimal.ONE);
			Instant observed = (m.gradedAt() != null) ? m.gradedAt() : event.publishedAt();
			for (UUID objective : event.objectiveIds()) {
				this.evidence.recordEvidence(new EvidenceRecord(m.studentId(), event.schoolId(), objective, EvidenceSource.ASSESSMENT_RESULT, m.resultId(),
						normalized, observed, m.gradedBy()));
			}
		}
	}

}
