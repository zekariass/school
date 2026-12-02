package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.grading.application.GradingModels.AssessmentView;
import com.nemaz.school.grading.application.MarklistModels.ComponentLinkRequest;
import com.nemaz.school.grading.application.MarklistModels.PlanRequest;
import com.nemaz.school.grading.application.MarklistModels.PlanUpdateRequest;
import com.nemaz.school.grading.application.MarklistModels.PlanView;
import com.nemaz.school.grading.application.AssessmentPlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Assessment plans of a class (M40): weighted components per subject and period, for the people who grade the subject (a plan is
 * staff only: a student or a guardian has no access to it). 404 for a caller who cannot see the school or class, 403
 * {@code grading.not_allowed} for one who sees the class but not its marks, 403 {@code grading.subject_not_allowed} for a subject
 * they may not write, 404 {@code grading.plan_not_found} for a plan of a subject they may not read.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/classes/{classId}")
@Tag(name = "grading-plans")
public class PlanController {

	private final AssessmentPlanService plans;

	PlanController(AssessmentPlanService plans) {
		this.plans = plans;
	}

	@GetMapping("/assessment-plans")
	@Operation(operationId = "listAssessmentPlans", summary = "The assessment plans of a class (a subject teacher sees only the plans of their subjects)")
	public List<PlanView> list(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID academicPeriodId) {
		return this.plans.list(CurrentUser.require(), schoolId, classId, subjectId, academicPeriodId);
	}

	@PostMapping("/assessment-plans")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createAssessmentPlan",
			summary = "A new plan (a draft) of a subject in an academic period with its weighted components. 400 grading.subject_invalid / period_invalid / scheme_invalid / component_invalid; 409 grading.plan_exists / class_archived")
	public PlanView create(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PlanRequest r) {
		return this.plans.create(CurrentUser.require(), schoolId, classId, r);
	}

	@GetMapping("/assessment-plans/{planId}")
	@Operation(operationId = "getAssessmentPlan", summary = "One plan with its components and how many assessments belong to each. 404 grading.plan_not_found")
	public PlanView get(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID planId) {
		return this.plans.get(CurrentUser.require(), schoolId, classId, planId);
	}

	@PutMapping("/assessment-plans/{planId}")
	@Operation(operationId = "updateAssessmentPlan",
			summary = "Replaces the scheme and the components of a plan. An ACTIVE or LOCKED plan keeps weights adding up to 100 (409 grading.weights_must_total_100); a LOCKED plan (a result was entered) needs a reasonCode (400 grading.reason_required) and its period grades are recomputed; 409 grading.marklist_locked while the marklist is submitted, approved or published; 409 grading.component_in_use; 409 grading.plan_changed")
	public PlanView update(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID planId, @Valid @RequestBody PlanUpdateRequest r) {
		return this.plans.update(CurrentUser.require(), schoolId, classId, planId, r);
	}

	@PostMapping("/assessment-plans/{planId}/activate")
	@Operation(operationId = "activateAssessmentPlan", summary = "Makes a draft plan ACTIVE: its weights must add up to exactly 100. 409 grading.weights_must_total_100 / grading.plan_already_active")
	public PlanView activate(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID planId) {
		return this.plans.activate(CurrentUser.require(), schoolId, classId, planId);
	}

	@DeleteMapping("/assessment-plans/{planId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssessmentPlan", summary = "Deletes a plan that is not locked, has no assessment and no marklist. 409 grading.plan_locked / grading.plan_in_use")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID planId) {
		this.plans.delete(CurrentUser.require(), schoolId, classId, planId);
	}

	@PutMapping("/assessments/{assessmentId}/component")
	@Operation(operationId = "putAssessmentComponent",
			summary = "Puts an assessment into a component of its subject's plan (or takes it out: no componentId). The plan must be ACTIVE or LOCKED; on a LOCKED plan, or to move an assessment already in it, a reasonCode is required; the period grades are recomputed. 409 grading.plan_not_active / grading.marklist_locked / grading.assessment_published; 400 grading.component_invalid / grading.reason_required")
	public AssessmentView putComponent(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId,
			@Valid @RequestBody ComponentLinkRequest r) {
		return this.plans.link(CurrentUser.require(), schoolId, classId, assessmentId, r);
	}

}
