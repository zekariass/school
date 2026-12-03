package com.nemaz.school.lessonplans.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.lessonplans.domain.TemplateField;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of lesson planning. Every record that carries what a person wrote (titles, contents, comments) has a
 * redacting {@code toString}, so that nothing of it reaches a log by accident.
 */
public final class LessonPlanModels {

	private LessonPlanModels() {
	}

	public enum Level {

		ANNUAL, TERM, WEEKLY, DAILY;

		/** The level a plan of this level hangs under, null for ANNUAL. */
		Level parent() {
			return (this == ANNUAL) ? null : values()[ordinal() - 1];
		}

	}

	public enum Status {

		DRAFT, SUBMITTED, CHANGES_REQUESTED, APPROVED, ARCHIVED

	}

	public enum Decision {

		APPROVED, CHANGES_REQUESTED

	}

	/** Which plans a list shows. */
	public enum ListScope {

		/** Everything the caller may read. */
		ALL,
		/** The caller's own plans. */
		MINE,
		/** Submitted plans of other people that the caller may decide. */
		TO_REVIEW

	}

	public enum TemplateSource {

		/** A format published by a ministry of education. */
		MOE,
		/** A platform template (the samples included). */
		PLATFORM,
		/** A school's own format. */
		SCHOOL

	}

	// --- capabilities ---------------------------------------------------------------------------

	@Schema(name = "LessonPlanCapabilities", description = "For menus; the API decides again on every call")
	public record Capabilities(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The caller teaches a class or a lesson and may write plans") boolean canCreate,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "There are plans the caller may decide (lead teacher, appointed or permitted reviewer)") boolean canReview,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canReadAll,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canManage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Daily plans can be made from the published timetable") boolean timetableAvailable) {
	}

	// --- templates ------------------------------------------------------------------------------

	@Schema(name = "LessonPlanTemplate")
	public record TemplateView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(description = "Absent for platform, country and education-system templates") UUID schoolId, String countryCode,
			UUID educationSystemId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Level planLevel,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) TemplateSource source,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "A sample format, not an official one: label it so") boolean sample,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int templateVersion,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "In the school's list: the template a new plan of this level takes when none is named") boolean isDefault,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TemplateField> fields) {
	}

	@Schema(name = "LessonPlanTemplateFieldRequest")
	public record TemplateFieldRequest(@NotBlank(message = "validation.required") @Size(max = 40) String key,
			@NotNull(message = "validation.required") TemplateField.FieldType type, Boolean required,
			@Schema(description = "Default: 300 for TEXT, 4000 for LONG_TEXT, 500 for one activity") Integer maxLength,
			@NotNull(message = "validation.required") @Size(max = 10) Map<String, String> label) {

		@Override
		public String toString() {
			return "TemplateFieldRequest[key=" + this.key + "]";
		}

	}

	@Schema(name = "LessonPlanTemplateRequest", description = "A new template, or the next version of the template with this code (earlier versions are retired). A template's content never changes.")
	public record SchoolTemplateRequest(@NotBlank(message = "validation.required") @Size(max = 64) String code,
			@NotNull(message = "validation.required") Level planLevel, @NotNull(message = "validation.required") @Size(max = 10) Map<String, String> name,
			@NotNull(message = "validation.required") @Size(min = 1, max = 30) List<@Valid @NotNull TemplateFieldRequest> fields) {

		@Override
		public String toString() {
			return "SchoolTemplateRequest[code=" + this.code + "]";
		}

	}

	@Schema(name = "LessonPlanPlatformTemplateRequest")
	public record PlatformTemplateRequest(@NotBlank(message = "validation.required") @Size(max = 64) String code,
			@NotNull(message = "validation.required") Level planLevel, @NotNull(message = "validation.required") @Size(max = 10) Map<String, String> name,
			@NotNull(message = "validation.required") @Size(min = 1, max = 30) List<@Valid @NotNull TemplateFieldRequest> fields,
			@NotNull(message = "validation.required") @Schema(allowableValues = { "MOE", "PLATFORM" }) TemplateSource source,
			@Schema(description = "ISO 3166-1 alpha-2; absent: every country") @Size(min = 2, max = 2) String countryCode, UUID educationSystemId,
			@Schema(description = "A sample format (PLATFORM only)") Boolean sample) {

		@Override
		public String toString() {
			return "PlatformTemplateRequest[code=" + this.code + "]";
		}

	}

	@Schema(name = "LessonPlanTemplateActiveRequest")
	public record TemplateActiveRequest(@NotNull(message = "validation.required") Boolean active) {
	}

	// --- plans ----------------------------------------------------------------------------------

	@Schema(name = "LessonPlanSummary")
	public record PlanSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Level planLevel,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Status status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID ownerId, String ownerName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, String subjectName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicYearId, UUID academicPeriodId, UUID parentPlanId,
			LocalDate weekStart, LocalDate planDate, UUID timetableEntryId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int revision, Instant submittedAt, Instant approvedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant updatedAt) {

		@Override
		public String toString() {
			return "PlanSummary[id=" + this.id + "]";
		}

	}

	@Schema(name = "LessonPlanActions", description = "What the caller may do with this plan now")
	public record Actions(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canEdit,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canSubmit,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canReview,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canArchive,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canDelete) {
	}

	@Schema(name = "LessonPlanReview")
	public record ReviewView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int revision,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID reviewerId, String reviewerName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Decision decision, String comment,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant decidedAt) {

		@Override
		public String toString() {
			return "ReviewView[id=" + this.id + "]";
		}

	}

	@Schema(name = "LessonPlanRevisionRef")
	public record RevisionRef(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int revision,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant submittedAt) {
	}

	@Schema(name = "LessonPlanRevision", description = "A submitted revision exactly as it was submitted; it never changes")
	public record RevisionView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int revision,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> content,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> objectiveIds,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UUID> resourceIds,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant submittedAt) {

		@Override
		public String toString() {
			return "RevisionView[revision=" + this.revision + "]";
		}

	}

	@Schema(name = "LessonPlanResource", description = "A linked library resource the caller may read now")
	public record ResourceView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID resourceId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String resourceType) {

		@Override
		public String toString() {
			return "ResourceView[resourceId=" + this.resourceId + "]";
		}

	}

	@Schema(name = "LessonPlan", description = "A plan with its template (the layout to show or print it in), content, history and what the caller may do")
	public record PlanView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PlanSummary plan,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) TemplateView template,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "By section key: a string, or for ACTIVITIES a list of {description, minutes}") Map<String, Object> content,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Send it back when changing the plan") int version,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ResourceView> resources,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RevisionRef> revisions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewView> reviews,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Actions actions) {

		@Override
		public String toString() {
			return "PlanView[id=" + this.plan.id() + "]";
		}

	}

	@Schema(name = "LessonPlanCreateRequest", description = "TERM needs academicPeriodId, WEEKLY weekStart (a Monday), DAILY planDate. Without templateId the school's default template of the level is used.")
	public record CreateRequest(@NotNull(message = "validation.required") Level planLevel,
			@NotNull(message = "validation.required") UUID classId, @NotNull(message = "validation.required") UUID subjectId,
			@NotBlank(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String title, UUID templateId,
			UUID academicPeriodId, LocalDate weekStart, LocalDate planDate, UUID parentPlanId, @Size(max = 30) Map<String, Object> content) {

		@Override
		public String toString() {
			return "CreateRequest[planLevel=" + this.planLevel + ", classId=" + this.classId + "]";
		}

	}

	@Schema(name = "LessonPlanUpdateRequest", description = "Absent fields stay; content replaces the whole content. Changing a submitted, decided plan starts the next revision as a DRAFT.")
	public record UpdateRequest(@NotNull(message = "validation.required") Integer version,
			@Size(max = 200, message = "validation.tooLong") String title, @Size(max = 30) Map<String, Object> content, UUID parentPlanId,
			@Schema(description = "true removes the link to the plan one level up") Boolean clearParent) {

		@Override
		public String toString() {
			return "UpdateRequest[version=" + this.version + "]";
		}

	}

	@Schema(name = "LessonPlanReviewRequest", description = "revision is the submitted revision the reviewer read; asking for changes needs a comment")
	public record ReviewRequest(@NotNull(message = "validation.required") Integer revision,
			@NotNull(message = "validation.required") Decision decision, @Size(max = 2000, message = "validation.tooLong") String comment) {

		@Override
		public String toString() {
			return "ReviewRequest[revision=" + this.revision + ", decision=" + this.decision + "]";
		}

	}

	@Schema(name = "LessonPlanWeekRequest", description = "weekStart is a Monday")
	public record WeekRequest(@NotNull(message = "validation.required") LocalDate weekStart,
			@Schema(description = "A DAILY template; absent: the school's default") UUID templateId) {
	}

	@Schema(name = "LessonPlanWeekResult")
	public record WeekResult(@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The daily drafts made by this call") List<PlanSummary> created,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Lessons of the week that the caller leads") int lessons,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Of those, the ones that had a plan already") int alreadyPlanned) {
	}

	@Schema(name = "LessonPlanObjectivesRequest")
	public record ObjectivesRequest(@NotNull(message = "validation.required") @Size(max = 50) List<@NotNull UUID> objectiveIds) {
	}

	@Schema(name = "LessonPlanResourcesRequest")
	public record ResourcesRequest(@NotNull(message = "validation.required") @Size(max = 20) List<@NotNull UUID> resourceIds) {
	}

	// --- reviewers ------------------------------------------------------------------------------

	@Schema(name = "LessonPlanReviewerRequest", description = "Appoints an ACTIVE staff member as reviewer (a head of department); subjectId narrows it to one subject")
	public record ReviewerRequest(@NotNull(message = "validation.required") UUID userId, UUID subjectId) {
	}

	@Schema(name = "LessonPlanReviewer")
	public record ReviewerView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID userId, String displayName, UUID subjectId, String subjectName) {
	}

}
