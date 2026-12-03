package com.nemaz.school.lessonplans.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlatformTemplateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateActiveRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.TemplateView;
import com.nemaz.school.lessonplans.application.LessonPlanTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The platform's lesson-plan templates (general, country and education-system ones). A format is data: an official one is added
 * here, with no code change. They carry no school data, so no school feature is involved. {@code platform.lesson_plans.manage}.
 */
@RestController
@RequestMapping("/api/v1/platform/lesson-plan-templates")
@Tag(name = "lessonPlans")
public class PlatformLessonPlanTemplateController {

	private final LessonPlanTemplateService templates;

	PlatformLessonPlanTemplateController(LessonPlanTemplateService templates) {
		this.templates = templates;
	}

	@GetMapping
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_LESSON_PLANS_MANAGE + "')")
	@Operation(operationId = "listPlatformLessonPlanTemplates", summary = "Every platform template, retired versions included")
	public List<TemplateView> list() {
		return this.templates.platformTemplates();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_LESSON_PLANS_MANAGE + "')")
	@Operation(operationId = "createPlatformLessonPlanTemplate",
			summary = "A new format or the next version of one (earlier versions are retired). 400 lesson_plan.template_code_invalid / template_fields_invalid / labels_invalid / template_source_invalid / country_unknown / education_system_unknown; 409 lesson_plan.template_level_conflict")
	public TemplateView create(@Valid @RequestBody PlatformTemplateRequest request) {
		return this.templates.createForPlatform(request);
	}

	@PutMapping("/{templateId}/active")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_LESSON_PLANS_MANAGE + "')")
	@Operation(operationId = "setPlatformLessonPlanTemplateActive", summary = "Retire or bring back a platform template. 404 lesson_plan.template_not_found")
	public TemplateView setActive(@PathVariable UUID templateId, @Valid @RequestBody TemplateActiveRequest request) {
		return this.templates.setActive(null, templateId, request.active());
	}

}
