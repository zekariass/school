package com.nemaz.school.curriculum;

import java.util.Optional;
import java.util.UUID;

/**
 * The write port for learning evidence (spec section 127: evidence is not mastery). Later modules call it from their own
 * idempotent listeners when a result is finalized, a quiz attempt is graded or a portfolio item is approved.
 * <p>
 * Evidence is children's data: it is never shown to classmates, and M16a has no read endpoint at all. The row is unique per
 * (student, objective, source type, source id), so a listener that runs twice, or a re-graded attempt, updates one row.
 */
public interface LearningEvidence {

	/**
	 * Records (or updates) one piece of evidence. Joins the caller's transaction.
	 *
	 * @return the evidence id, or empty when the school has the {@code curriculum} feature off (nothing is written: the module
	 *         ships switched off and a listener must not fail because of it)
	 * @throws com.nemaz.school.common.error.ApiException 422 for a score outside 0..1 ({@code curriculum.evidence_score_invalid}),
	 *         a student who has no row in the school ({@code curriculum.evidence_student_not_in_school}) or an objective that
	 *         does not exist or whose version is a draft ({@code curriculum.objective_unavailable})
	 */
	Optional<UUID> recordEvidence(EvidenceRecord evidence);

}
