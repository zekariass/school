package com.nemaz.school.timetable.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The requests, views and enumerations of the academic plan API (M37b). Names are unique across the OpenAPI document. */
public final class PlanModels {

	private PlanModels() {
	}

	public enum PlanStatus {

		DRAFT, PUBLISHED, ARCHIVED

	}

	public enum PlanItemType {

		TERM_START, TERM_END, EXAM_WINDOW, HOLIDAY, ACTIVITY, DEADLINE, MEETING, TRAINING

	}

	@Schema(name = "AcademicPlanRequest",
			description = "A new DRAFT plan for an academic year; campusId makes it the plan of one campus (else the whole school's). notifyOnPublish asks for one generic notification (the school's name only) to the school's guardians and staff when the plan is first published; default false")
	public record PlanRequest(@NotBlank(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String name,
			@NotNull(message = "validation.required") UUID academicYearId, UUID campusId, Boolean notifyOnPublish) {
	}

	@Schema(name = "AcademicPlanUpdateRequest", description = "Renames a plan or changes whether its first publication notifies; absent fields stay")
	public record PlanUpdateRequest(@Size(max = 200, message = "validation.tooLong") String name, Boolean notifyOnPublish) {
	}

	@Schema(name = "AcademicPlanItemRequest",
			description = "One dated item of a plan. startsOn and endsOn are inclusive Gregorian dates in the school's (campus's) zone, inside the plan's academic year, at most 366 days apart; TERM_START, TERM_END and DEADLINE are one day. academicPeriodId (a term of the same year) is optional; gradeLevelId limits the item to a grade level (school-wide plans only)")
	public record PlanItemRequest(@NotNull(message = "validation.required") PlanItemType itemType,
			@NotBlank(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String title,
			@Size(max = 2000, message = "validation.tooLong") String description, @NotNull(message = "validation.required") LocalDate startsOn,
			@NotNull(message = "validation.required") LocalDate endsOn, UUID academicPeriodId, UUID gradeLevelId) {
	}

	@Schema(name = "AcademicPlanItem")
	public record PlanItemView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID planId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PlanItemType itemType,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, String description,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate startsOn,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate endsOn, UUID academicPeriodId, UUID gradeLevelId,
			@Schema(description = "The calendar event made from this item; null while the plan is not published") UUID eventId) {
	}

	@Schema(name = "AcademicPlan")
	public record PlanView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicYearId, UUID campusId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PlanStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean notifyOnPublish, UUID publishedBy, Instant publishedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int itemCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt) {
	}

	@Schema(name = "AcademicPlanDetail", description = "A plan with its items, by date")
	public record PlanDetailView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PlanView plan,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PlanItemView> items) {
	}

}
