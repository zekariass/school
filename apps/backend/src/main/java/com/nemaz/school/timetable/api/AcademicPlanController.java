package com.nemaz.school.timetable.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.timetable.application.PlanModels.PlanDetailView;
import com.nemaz.school.timetable.application.PlanModels.PlanItemRequest;
import com.nemaz.school.timetable.application.PlanModels.PlanItemView;
import com.nemaz.school.timetable.application.PlanModels.PlanRequest;
import com.nemaz.school.timetable.application.PlanModels.PlanStatus;
import com.nemaz.school.timetable.application.PlanModels.PlanUpdateRequest;
import com.nemaz.school.timetable.application.PlanModels.PlanView;
import com.nemaz.school.timetable.application.PlanService;
import com.nemaz.school.timetable.application.TimetableAccess;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The annual academic plan: dated items (term dates, exam windows, holidays, activities, deadlines, meetings, training days) that
 * become all-day calendar events when the plan is published. Everything here needs {@code school.timetable.manage} (404 for a
 * caller who cannot see the school, 403 for a member without the permission, 403 {@code timetable.feature_disabled} when the school
 * has no timetable); what everybody else reads is the calendar.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/timetable/academic-plans")
@Tag(name = "timetable")
public class AcademicPlanController {

	private final TimetableAccess access;

	private final PlanService plans;

	AcademicPlanController(TimetableAccess access, PlanService plans) {
		this.access = access;
		this.plans = plans;
	}

	@GetMapping
	@Operation(operationId = "listAcademicPlans", summary = "The school's academic plans, newest first within each academic year, optionally by status or academic year")
	public List<PlanView> list(@PathVariable UUID schoolId, @RequestParam(required = false) PlanStatus status,
			@RequestParam(required = false) UUID academicYearId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.list(schoolId, status, academicYearId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createAcademicPlan",
			summary = "Create an empty DRAFT plan for an academic year (campusId for the plan of one campus). 400 timetable.academic_year_invalid / campus_invalid / academic_plan.name_required")
	public PlanDetailView create(@PathVariable UUID schoolId, @Valid @RequestBody PlanRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.create(schoolId, r);
	}

	@GetMapping("/{planId}")
	@Operation(operationId = "getAcademicPlan", summary = "One plan with its items, by date. 404 academic_plan.not_found")
	public PlanDetailView get(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.get(schoolId, planId);
	}

	@PatchMapping("/{planId}")
	@Operation(operationId = "updateAcademicPlan",
			summary = "Rename a plan or change whether its first publication notifies (the school's guardians and staff, school name only). 409 academic_plan.archived")
	public PlanDetailView update(@PathVariable UUID schoolId, @PathVariable UUID planId, @Valid @RequestBody PlanUpdateRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.update(schoolId, planId, r);
	}

	@DeleteMapping("/{planId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAcademicPlan", summary = "Delete a DRAFT plan with its items. 409 academic_plan.not_draft (unpublish a published plan first; an archived one is kept)")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.plans.delete(schoolId, planId);
	}

	// --- items ------------------------------------------------------------------------------------

	@PostMapping("/{planId}/items")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "addAcademicPlanItem",
			summary = "Add a dated item. In a published plan its calendar event is made at once. 400 academic_plan.item_dates_invalid / item_outside_year / academic_period_invalid / grade_level_invalid / grade_level_campus_conflict / title_required; 409 academic_plan.archived / too_many_items")
	public PlanItemView addItem(@PathVariable UUID schoolId, @PathVariable UUID planId, @Valid @RequestBody PlanItemRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.addItem(schoolId, planId, r);
	}

	@PutMapping("/{planId}/items/{itemId}")
	@Operation(operationId = "replaceAcademicPlanItem",
			summary = "Replace an item. In a published plan its calendar event moves with it (same event, new dates and text). Same errors as adding; 404 academic_plan.item_not_found")
	public PlanItemView replaceItem(@PathVariable UUID schoolId, @PathVariable UUID planId, @PathVariable UUID itemId,
			@Valid @RequestBody PlanItemRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.replaceItem(schoolId, planId, itemId, r);
	}

	@DeleteMapping("/{planId}/items/{itemId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAcademicPlanItem", summary = "Remove an item; in a published plan its calendar event is removed with it. 404 academic_plan.item_not_found; 409 academic_plan.archived")
	public void deleteItem(@PathVariable UUID schoolId, @PathVariable UUID planId, @PathVariable UUID itemId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.plans.deleteItem(schoolId, planId, itemId);
	}

	// --- publishing -------------------------------------------------------------------------------

	@PostMapping("/{planId}/publish")
	@Operation(operationId = "publishAcademicPlan",
			summary = "Publish a DRAFT: one all-day calendar event per item, in the school's (campus's) zone, visible by the calendar's own rules. On a plan that is already published it reconciles the events (a retry is safe). Tells the school only when the plan asked for it and only the first time. 409 academic_plan.empty / already_published / archived; 403 calendar.feature_disabled")
	public PlanDetailView publish(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.publish(schoolId, planId);
	}

	@PostMapping("/{planId}/unpublish")
	@Operation(operationId = "unpublishAcademicPlan",
			summary = "Back to DRAFT: every calendar event of the plan is removed (nobody is told). A DRAFT stays as it is. 409 academic_plan.archived")
	public PlanDetailView unpublish(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.unpublish(schoolId, planId);
	}

	@PostMapping("/{planId}/archive")
	@Operation(operationId = "archiveAcademicPlan",
			summary = "Freeze the plan: it can no longer change, and its events stay in the calendar as the record of the year. Already archived: no change")
	public PlanDetailView archive(@PathVariable UUID schoolId, @PathVariable UUID planId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.plans.archive(schoolId, planId);
	}

}
