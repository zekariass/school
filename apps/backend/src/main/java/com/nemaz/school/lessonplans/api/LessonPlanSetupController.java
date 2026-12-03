package com.nemaz.school.lessonplans.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewerRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewerView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.SchoolTemplateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateActiveRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateView;
import com.nemaz.school.lessonplans.application.LessonPlanReviewerService;
import com.nemaz.school.lessonplans.application.LessonPlanSetup;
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

/** A school's lesson-plan templates and appointed reviewers. */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}")
@Tag(name = "lessonPlans")
public class LessonPlanSetupController {

	private final LessonPlanSetup setup;

	private final LessonPlanReviewerService reviewers;

	LessonPlanSetupController(LessonPlanSetup setup, LessonPlanReviewerService reviewers) {
		this.setup = setup;
		this.reviewers = reviewers;
	}

	@GetMapping("/lesson-plan-templates")
	@Operation(operationId = "listLessonPlanTemplates",
			summary = "The active templates the school may use (its own and those of its country, education system and the platform), each level's default marked. sample = not an official format")
	public List<TemplateView> templates(@PathVariable UUID schoolId, @RequestParam(required = false) Level planLevel) {
		return this.setup.templates(CurrentUser.require(), schoolId, planLevel);
	}

	@PostMapping("/lesson-plan-templates")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createLessonPlanTemplate",
			summary = "The school's own format, or its next version. school.lesson_plans.manage. 400 lesson_plan.template_code_invalid / template_fields_invalid / labels_invalid; 409 lesson_plan.template_level_conflict")
	public TemplateView createTemplate(@PathVariable UUID schoolId, @Valid @RequestBody SchoolTemplateRequest request) {
		return this.setup.createTemplate(CurrentUser.require(), schoolId, request);
	}

	@PutMapping("/lesson-plan-templates/{templateId}/active")
	@Operation(operationId = "setLessonPlanTemplateActive",
			summary = "Retire or bring back a template of this school (plans written against it keep it). school.lesson_plans.manage. 404 lesson_plan.template_not_found")
	public TemplateView setTemplateActive(@PathVariable UUID schoolId, @PathVariable UUID templateId,
			@Valid @RequestBody TemplateActiveRequest request) {
		return this.setup.setTemplateActive(CurrentUser.require(), schoolId, templateId, request.active());
	}

	@GetMapping("/lesson-plan-reviewers")
	@Operation(operationId = "listLessonPlanReviewers", summary = "The appointed reviewers (heads of department). school.lesson_plans.manage")
	public List<ReviewerView> reviewers(@PathVariable UUID schoolId) {
		return this.reviewers.list(CurrentUser.require(), schoolId);
	}

	@PostMapping("/lesson-plan-reviewers")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "appointLessonPlanReviewer",
			summary = "Appoint an ACTIVE staff member as reviewer of one subject or all. 400 lesson_plan.reviewer_invalid / subject_invalid; 409 lesson_plan.reviewer_exists")
	public ReviewerView appoint(@PathVariable UUID schoolId, @Valid @RequestBody ReviewerRequest request) {
		return this.reviewers.appoint(CurrentUser.require(), schoolId, request);
	}

	@DeleteMapping("/lesson-plan-reviewers/{reviewerId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "removeLessonPlanReviewer", summary = "End an appointment. 404 lesson_plan.reviewer_not_found")
	public void remove(@PathVariable UUID schoolId, @PathVariable UUID reviewerId) {
		this.reviewers.remove(CurrentUser.require(), schoolId, reviewerId);
	}

}
