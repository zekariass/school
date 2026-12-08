package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.UUID;

import com.nemaz.school.grading.application.GradingModels.AssessmentView;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;

/** Requests and views of "this assignment counts in the gradebook" (the M18 link). */
public final class AssignmentLinkModels {

	private AssignmentLinkModels() {
	}

	@Schema(name = "GradingAssignmentLinkRequest", description = """
			Makes an assignment count in the gradebook, or changes how it counts. Either assessmentId (an existing, unpublished assessment of \
			the class to take the assignment's marks; nothing else with it), or what a new assessment needs: maxScore (required), and \
			optionally subjectId (must be the assignment's own when it has one), academicPeriodId (default: the assignment's) and weight \
			(absent or 0: not counted in the period grade). On an assignment that already counts, the given academicPeriodId, maxScore and \
			weight change its assessment; absent fields stay.""")
	public record AssignmentLinkRequest(UUID assessmentId, UUID subjectId, UUID academicPeriodId,
			@DecimalMin("0.01") @Digits(integer = 5, fraction = 2) BigDecimal maxScore,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight) {
	}

	@Schema(name = "GradingAssignmentLink", description = "How an assignment stands to the gradebook, for its reviewing teachers")
	public record AssignmentLinkView(
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The school has grading switched on") boolean enabled,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED,
					description = "The caller may link, change or unlink it now (decided by the server)") boolean canChange,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED,
					description = "The linked assessment's subject and period have an assessment plan: it counts only inside a component of the plan") boolean planActive,
			@Schema(description = "The assessment the assignment's marks come into; absent when it does not count in the gradebook") AssessmentView assessment) {
	}

}
