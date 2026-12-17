package com.nemaz.school.lessonplans.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Capabilities;
import com.nemaz.school.lessonplans.application.LessonPlanModels.CreateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Level;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ListScope;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ObjectivesRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanSummary;
import com.nemaz.school.lessonplans.application.LessonPlanModels.PlanView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ResourcesRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.ReviewRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.RevisionView;
import com.nemaz.school.lessonplans.application.LessonPlanModels.Status;
import com.nemaz.school.lessonplans.application.LessonPlanModels.UpdateRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.WeekRequest;
import com.nemaz.school.lessonplans.application.LessonPlanModels.WeekResult;
import com.nemaz.school.lessonplans.application.LessonPlanPrintService;
import com.nemaz.school.lessonplans.application.LessonPlanService;
import com.nemaz.school.lessonplans.application.LessonPlanWeekService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lesson plans. Staff only: students, guardians and everybody else get 404 {@code school.not_found}; a school without lesson
 * planning gets 403 {@code lesson_plan.feature_disabled}; a plan the caller may not read is 404 {@code lesson_plan.not_found}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/lesson-plans")
@Tag(name = "lessonPlans")
public class LessonPlanController {

	private final LessonPlanService plans;

	private final LessonPlanWeekService weeks;

	private final LessonPlanPrintService printing;

	LessonPlanController(LessonPlanService plans, LessonPlanWeekService weeks, LessonPlanPrintService printing) {
		this.plans = plans;
		this.weeks = weeks;
		this.printing = printing;
	}

	@GetMapping("/capabilities")
	@Operation(operationId = "getLessonPlanCapabilities", summary = "What the signed-in staff member can do with lesson plans here; enabled false while the school has lesson planning off")
	public Capabilities capabilities(@PathVariable UUID schoolId) {
		return this.plans.capabilities(CurrentUser.require(), schoolId);
	}

	@GetMapping
	@Operation(operationId = "listLessonPlans",
			summary = "The plans the caller may read, newest first: scope ALL (default), MINE or TO_REVIEW (submitted plans the caller may decide). from/to filter daily and weekly plans by their date")
	public CursorPage<PlanSummary> list(@PathVariable UUID schoolId, @RequestParam(required = false) ListScope scope,
			@RequestParam(required = false) Status status, @RequestParam(required = false) Level planLevel,
			@RequestParam(required = false) UUID classId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID ownerId, @RequestParam(required = false) LocalDate from,
			@RequestParam(required = false) LocalDate to, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.plans.list(CurrentUser.require(), schoolId, scope, status, planLevel, classId, subjectId, ownerId, from, to, cursor, limit);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createLessonPlan",
			summary = "A new DRAFT of a class and subject the caller teaches. 403 lesson_plan.not_teacher; 400 lesson_plan.class_invalid / subject_invalid / dates_invalid / week_start_invalid / period_invalid / outside_year / parent_invalid / template_invalid / title_required / content_*; 409 lesson_plan.no_template")
	public PlanView create(@PathVariable UUID schoolId, @Valid @RequestBody CreateRequest request) {
		return this.plans.create(CurrentUser.require(), schoolId, request);
	}

	@PostMapping("/week")
	@Idempotent
	@Operation(operationId = "planLessonWeek",
			summary = "Make the week's daily drafts from the published timetable: one for every lesson the caller leads that has none yet. Safe to repeat. 409 lesson_plan.timetable_unavailable / no_template; 400 lesson_plan.week_start_invalid / template_invalid")
	public WeekResult planWeek(@PathVariable UUID schoolId, @Valid @RequestBody WeekRequest request) {
		return this.weeks.planWeek(CurrentUser.require(), schoolId, request);
	}

	@GetMapping("/{planId}")
	@Operation(operationId = "getLessonPlan", summary = "One plan with its template, content, linked resources, submissions and reviews")
	public PlanView get(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		return this.plans.get(CurrentUser.require(), schoolId, planId);
	}

	@PatchMapping("/{planId}")
	@Operation(operationId = "updateLessonPlan",
			summary = "The author changes the plan. After a submission the change starts the next revision as a DRAFT. 403 lesson_plan.not_owner; 409 lesson_plan.version_conflict / archived; 400 lesson_plan.content_* / title_required / parent_invalid")
	public PlanView update(@PathVariable UUID schoolId, @PathVariable UUID planId, @Valid @RequestBody UpdateRequest request) {
		return this.plans.update(CurrentUser.require(), schoolId, planId, request);
	}

	@DeleteMapping("/{planId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteLessonPlan", summary = "The author deletes a plan that was never submitted. 409 lesson_plan.has_history (archive it)")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		this.plans.delete(CurrentUser.require(), schoolId, planId);
	}

	@PostMapping("/{planId}/submit")
	@Operation(operationId = "submitLessonPlan",
			summary = "Submit the draft for review: the revision is kept as submitted. 409 lesson_plan.not_draft; 422 lesson_plan.required_fields_missing (fields)")
	public PlanView submit(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		return this.plans.submit(CurrentUser.require(), schoolId, planId);
	}

	@PostMapping("/{planId}/review")
	@Operation(operationId = "reviewLessonPlan",
			summary = "Approve the submitted revision or ask for changes (with a comment). Never one's own. 403 lesson_plan.self_review / review_denied; 409 lesson_plan.not_submitted / revision_changed; 400 lesson_plan.comment_required")
	public PlanView review(@PathVariable UUID schoolId, @PathVariable UUID planId, @Valid @RequestBody ReviewRequest request) {
		return this.plans.review(CurrentUser.require(), schoolId, planId, request);
	}

	@PostMapping("/{planId}/archive")
	@Operation(operationId = "archiveLessonPlan", summary = "The author puts the plan away: it no longer changes and frees its timetable lesson")
	public PlanView archive(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		return this.plans.archive(CurrentUser.require(), schoolId, planId);
	}

	@GetMapping("/{planId}/revisions/{revision}")
	@Operation(operationId = "getLessonPlanRevision", summary = "A submitted revision exactly as it was submitted. 404 lesson_plan.revision_not_found")
	public RevisionView revision(@PathVariable UUID schoolId, @PathVariable UUID planId, @PathVariable int revision) {
		return this.plans.revision(CurrentUser.require(), schoolId, planId, revision);
	}

	@GetMapping("/{planId}/objectives")
	@Operation(operationId = "getLessonPlanObjectives", summary = "The curriculum objectives the plan is tagged with (empty while the school has the curriculum off)")
	public List<ObjectiveTag> objectives(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		return this.plans.objectives(CurrentUser.require(), schoolId, planId);
	}

	@PutMapping("/{planId}/objectives")
	@Operation(operationId = "setLessonPlanObjectives",
			summary = "The author sets the plan's curriculum objectives. 403 curriculum.feature_disabled; 422 curriculum.objective_unavailable / too_many_tags")
	public List<ObjectiveTag> replaceObjectives(@PathVariable UUID schoolId, @PathVariable UUID planId,
			@Valid @RequestBody ObjectivesRequest request) {
		return this.plans.replaceObjectives(CurrentUser.require(), schoolId, planId, request.objectiveIds());
	}

	@PutMapping("/{planId}/resources")
	@Operation(operationId = "setLessonPlanResources",
			summary = "The author sets the linked library resources (at most 20, each readable by the author). 422 lesson_plan.resource_unavailable")
	public PlanView replaceResources(@PathVariable UUID schoolId, @PathVariable UUID planId, @Valid @RequestBody ResourcesRequest request) {
		return this.plans.replaceResources(CurrentUser.require(), schoolId, planId, request.resourceIds());
	}

	@GetMapping("/{planId}/pdf")
	@Operation(operationId = "printLessonPlan", summary = """
			The plan as a PDF in its template's layout (made now, stored nowhere), for exactly those who may read the plan. language is \
			optional (else the request's; the section headings fall back to English). A sample format says so on every page. \
			Never cached. 404 lesson_plan.not_found; 422 lesson_plan.unprintable_text (fields); 429 lesson_plan.print_rate_limited""",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))))
	public ResponseEntity<byte[]> print(@PathVariable UUID schoolId, @PathVariable UUID planId, @RequestParam(required = false) String language) {
		LessonPlanPrintService.Printed printed = this.printing.print(CurrentUser.require(), schoolId, planId, language);
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_PDF)
			.cacheControl(CacheControl.noStore())
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(printed.fileName()).build().toString())
			.body(printed.bytes());
	}

}
