package com.nemaz.school.grading;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * The rubrics of the gradebook, read by other modules that give formal feedback with a rubric (M20: portfolio feedback). A rubric is
 * the teacher's own text (criteria and levels), never a child's data. <b>Authorization stays here</b>: {@link #usable} returns a rubric
 * only to a person who may use it in an assessment of the school (its owner, any teacher or grading manager when the rubric is shared
 * with the SCHOOL, a holder of {@code school.grading.manage}); the caller keeps a snapshot, because a rubric may be edited or deleted
 * later. The call never throws for a rubric the user may not use (it is empty), so a caller may safely continue its own transaction.
 */
public interface RubricCatalog {

	/** The rubric of {@code schoolId} that {@code user} may use, with its criteria and levels in order; empty otherwise. */
	Optional<RubricSnapshot> usable(CurrentUser user, UUID schoolId, UUID rubricId);

	/** A rubric as it was read: its criteria and their levels, in display order. */
	record RubricSnapshot(UUID id, String title, List<CriterionSnapshot> criteria) {

		/** The most the rubric can give: the best level of each criterion times the criterion's weight. */
		public BigDecimal maxScore() {
			BigDecimal total = BigDecimal.ZERO;
			for (CriterionSnapshot c : this.criteria) {
				total = total.add(c.maxPoints().multiply(c.weight()));
			}
			return total;
		}

	}

	record CriterionSnapshot(UUID id, String title, BigDecimal weight, List<LevelSnapshot> levels) {

		public BigDecimal maxPoints() {
			return this.levels.stream().map(LevelSnapshot::points).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
		}

	}

	record LevelSnapshot(UUID id, String label, BigDecimal points) {
	}

}
