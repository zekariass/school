package com.nemaz.school.portfolio.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.portfolio.application.PortfolioFeedbackService;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioFeedbackRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioFeedbackView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioObjectivesRequest;
import com.nemaz.school.portfolio.application.PortfolioObjectiveTags;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Formal teacher feedback with rubrics and the learning-objective tags of an item (rule book P11 and P12). The feedback is read
 * only by the student, their own guardians (an APPROVED, guardian-visible item) and the item's reviewers, whatever the item's
 * audience. Every endpoint answers 403 {@code portfolio.full_disabled} while the school has not been given the full portfolio.
 */
@RestController
@Tag(name = "portfolio")
public class PortfolioFeedbackController {

	private static final String BASE = "/api/v1/schools/{schoolId}/portfolio/items/{itemId}";

	private final PortfolioFeedbackService feedback;

	private final PortfolioObjectiveTags objectives;

	PortfolioFeedbackController(PortfolioFeedbackService feedback, PortfolioObjectiveTags objectives) {
		this.feedback = feedback;
		this.objectives = objectives;
	}

	@PostMapping(BASE + "/feedback")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createPortfolioFeedback",
			summary = "Adds formal feedback to a SUBMITTED or APPROVED item (its reviewers: the class's LEAD and CO_TEACHERs, the SUBJECT_TEACHER of its subject, class managers, holders of school.portfolios.review). Plain text (at most 2000 characters) and/or a rubric of the school the caller may use (grading rubrics) with exactly one level per criterion; the rubric is kept as a snapshot. 400 portfolio.feedback_required / portfolio.rubric_invalid / portfolio.feedback_scores_invalid, 403 portfolio.review_not_allowed, 409 portfolio.feedback_not_available (draft, archived, rejected) or moderation.content_held, 429 portfolio.rate_limited")
	public PortfolioFeedbackView create(@PathVariable UUID schoolId, @PathVariable UUID itemId,
			@Valid @RequestBody PortfolioFeedbackRequest request) {
		return this.feedback.create(CurrentUser.require(), schoolId, itemId, request);
	}

	@GetMapping(BASE + "/feedback")
	@Operation(operationId = "listPortfolioFeedback",
			summary = "The item's feedback, oldest first, keyset paged: for the student, their own guardians (live link; only while the item is APPROVED and its effective visibility reaches the guardians) and the item's reviewers. 403 portfolio.feedback_not_allowed for classmates and everybody else who sees the item")
	public CursorPage<PortfolioFeedbackView> list(@PathVariable UUID schoolId, @PathVariable UUID itemId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.feedback.list(CurrentUser.require(), schoolId, itemId, cursor, limit);
	}

	@PatchMapping(BASE + "/feedback/{feedbackId}")
	@Operation(operationId = "updatePortfolioFeedback",
			summary = "The author replaces their feedback (same body as creating it). 403 portfolio.feedback_edit_not_allowed for somebody else's, 409 portfolio.feedback_not_available once the item is not SUBMITTED or APPROVED")
	public PortfolioFeedbackView update(@PathVariable UUID schoolId, @PathVariable UUID itemId, @PathVariable UUID feedbackId,
			@Valid @RequestBody PortfolioFeedbackRequest request) {
		return this.feedback.update(CurrentUser.require(), schoolId, itemId, feedbackId, request);
	}

	@DeleteMapping(BASE + "/feedback/{feedbackId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "retractPortfolioFeedback",
			summary = "The author withdraws their feedback: the text and the rubric scores are erased. 403 portfolio.feedback_edit_not_allowed for somebody else's")
	public void retract(@PathVariable UUID schoolId, @PathVariable UUID itemId, @PathVariable UUID feedbackId) {
		this.feedback.retract(CurrentUser.require(), schoolId, itemId, feedbackId);
	}

	@GetMapping(BASE + "/objectives")
	@Operation(operationId = "getPortfolioItemObjectives",
			summary = "The learning objectives the item is tagged with: whoever may read the item (empty while the school's curriculum feature is off; 403 portfolio.full_disabled while the full portfolio is off)")
	public List<ObjectiveTag> objectives(@PathVariable UUID schoolId, @PathVariable UUID itemId) {
		return this.objectives.tags(CurrentUser.require(), schoolId, itemId);
	}

	@PutMapping(BASE + "/objectives")
	@Operation(operationId = "replacePortfolioItemObjectives",
			summary = "Makes the item's tags exactly objectiveIds (an empty list removes them all): the item's reviewers, not on an ARCHIVED item. 403 curriculum.tag_denied for a reader who may not, curriculum.feature_disabled while the school's curriculum feature is off")
	public List<ObjectiveTag> replaceObjectives(@PathVariable UUID schoolId, @PathVariable UUID itemId,
			@Valid @RequestBody PortfolioObjectivesRequest request) {
		return this.objectives.replace(CurrentUser.require(), schoolId, itemId, request);
	}

}
