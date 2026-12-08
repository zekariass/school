package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.AssignmentLinkModels.AssignmentLinkRequest;
import com.nemaz.school.grading.application.AssignmentLinkModels.AssignmentLinkView;
import com.nemaz.school.grading.application.AssignmentLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * "This assignment counts in the gradebook": for the assignment's reviewing teachers only (the 404 and 403 of the assignment
 * endpoints), who write the marks of its subject. Families have no part here: they read the published results of the gradebook.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/assignments/{assignmentId}/gradebook")
@Tag(name = "grading")
public class AssignmentLinkController {

	private final AssignmentLinkService links;

	AssignmentLinkController(AssignmentLinkService links) {
		this.links = links;
	}

	@GetMapping
	@Operation(operationId = "getAssignmentGradebookLink",
			summary = "Whether the assignment counts in the gradebook and in which assessment (the assignment's reviewing teachers; enabled=false while the school has grading off). 404 assignments.not_found; 403 assignments.not_allowed")
	public AssignmentLinkView get(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		return this.links.get(CurrentUser.require(), schoolId, assignmentId);
	}

	@PutMapping
	@Operation(operationId = "putAssignmentGradebookLink",
			summary = "Makes the assignment count in the gradebook (a new ASSIGNMENT assessment, or an existing unpublished one) or changes its period, maximum or weight. Marks the assignment already holds (group marks, MISSING, EXCUSED) come in as drafts; families see them only when the gradebook publishes. 400 grading.max_score_required / subject_invalid / period_invalid / assignment_link_invalid; 403 grading.feature_disabled / subject_not_allowed; 409 grading.assignment_already_linked / assignment_not_linkable / assignment_marks_conflict / assignment_mark_above_maximum / assessment_published / assessment_has_results / marklist_locked / period_grades_published / period_results_published / class_archived, assignments.invalid_state")
	public AssignmentLinkView put(@PathVariable UUID schoolId, @PathVariable UUID assignmentId, @Valid @RequestBody AssignmentLinkRequest r) {
		return this.links.put(CurrentUser.require(), schoolId, assignmentId, r);
	}

	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssignmentGradebookLink",
			summary = "The assignment no longer counts. Marks are never destroyed: an assessment made from the assignment that holds none is removed, any other stays in the gradebook with its marks. 404 grading.assignment_not_linked; 409 grading.class_archived")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID assignmentId) {
		this.links.remove(CurrentUser.require(), schoolId, assignmentId);
	}

}
