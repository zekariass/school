package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.grading.application.GradingModels.GradebookStudent;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests, views and enumerations of the M40 part of the grading API: assessment plans, marklists, amendments, period results and
 * the family's view of them. Every schema name starts with {@code Grading} and is unique across the OpenAPI document. Marks, ranks,
 * notes and names of children appear only in the views that carry them to the people allowed to read them; the records that carry
 * them redact their {@code toString}, and none is ever put into a log, an event, an audit entry or a notification.
 */
public final class MarklistModels {

	private MarklistModels() {
	}

	// --- enumerations ----------------------------------------------------------------------------

	/** DRAFT (being written), ACTIVE (weights add up to 100: assessments may join), LOCKED (a result was entered: changes need a reason). */
	@Schema(name = "GradingPlanStatus")
	public enum PlanStatus {

		DRAFT, ACTIVE, LOCKED

	}

	@Schema(name = "GradingComponentType")
	public enum ComponentType {

		QUIZ, TEST, ASSIGNMENT, MIDTERM, FINAL, PROJECT, PARTICIPATION, CUSTOM

	}

	/** Why a locked plan changes (kept in the audit log as a code). */
	@Schema(name = "GradingPlanChangeReason")
	public enum PlanChangeReason {

		CORRECTION, SCHOOL_POLICY, ENTERED_IN_ERROR, OTHER

	}

	@Schema(name = "GradingMarklistStatus")
	public enum MarklistStatus {

		DRAFT, SUBMITTED, APPROVED, PUBLISHED, REOPENED

	}

	@Schema(name = "GradingReopenReason")
	public enum ReopenReason {

		CORRECTION, INCOMPLETE, ENTERED_IN_ERROR, OTHER

	}

	@Schema(name = "GradingAmendmentReason")
	public enum AmendmentReason {

		MARKING_ERROR, RECHECK, ENTRY_ERROR, APPEAL, OTHER

	}

	@Schema(name = "GradingAmendmentTarget")
	public enum AmendmentTarget {

		RESULT, PERIOD_GRADE

	}

	@Schema(name = "GradingAmendmentStatus")
	public enum AmendmentStatus {

		PENDING, APPROVED, REJECTED

	}

	@Schema(name = "GradingPromotionDecision")
	public enum PromotionDecision {

		NONE, PROMOTED, REPEAT, CONDITIONAL

	}

	/** Who sees a student's rank (D26): nobody, the staff of the class, or also the student and the guardians (their own rank only). */
	@Schema(name = "GradingRankVisibility")
	public enum RankVisibility {

		NONE, STAFF, OWN

	}

	@Schema(name = "GradingSchemeRounding")
	public enum SchemeRounding {

		HALF_UP, HALF_EVEN, CEILING, FLOOR

	}

	// --- plans ---------------------------------------------------------------------------------------

	@Schema(name = "GradingPlanComponentRequest", description = """
			One component of a plan (quizzes, a mid-term, a final ...): its share of the period grade (weights must add up to 100 for the plan to \
			be activated), the maximum marks it stands for (the default maximum of its assessments) and how many of its lowest assessment \
			marks are dropped (never the only one). Send the id of an existing component to keep it (and the assessments that belong to it).""")
	public record ComponentRequest(UUID id, @NotBlank(message = "validation.required") @Size(max = 80, message = "validation.tooLong") String name,
			@NotNull(message = "validation.required") ComponentType componentType,
			@NotNull(message = "validation.required") @DecimalMin("0.01") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weightPct,
			@NotNull(message = "validation.required") @DecimalMin("0.01") @Digits(integer = 5, fraction = 2) BigDecimal maxScore,
			@Min(0) @Max(10) Integer dropLowestN) {
	}

	@Schema(name = "GradingPlanRequest", description = "A new assessment plan (a draft) of a subject in a class and academic period, with its components (1 to 12). gradingSchemeId is a scheme of the school whose labels and rounding rule apply (none: the school's default)")
	public record PlanRequest(@NotNull(message = "validation.required") UUID subjectId,
			@NotNull(message = "validation.required") UUID academicPeriodId, UUID gradingSchemeId,
			@NotEmpty(message = "validation.required") @Size(max = 12) List<@Valid ComponentRequest> components) {
	}

	@Schema(name = "GradingPlanUpdateRequest", description = """
			Replaces the scheme and the components of a plan. Components that are left out go (409 grading.component_in_use while an assessment \
			belongs to one); on a LOCKED plan (a result was entered) a reasonCode is required, the period grades are recomputed from the marks and \
			a published marklist refuses the change (409 grading.marklist_locked)""")
	public record PlanUpdateRequest(UUID gradingSchemeId, @NotEmpty(message = "validation.required") @Size(max = 12) List<@Valid ComponentRequest> components,
			PlanChangeReason reasonCode, Integer expectedVersion) {
	}

	@Schema(name = "GradingPlanComponent")
	public record ComponentView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ComponentType componentType,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal weightPct,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal maxScore,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int dropLowestN,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sortOrder,
			@Schema(description = "Assessments that belong to the component", requiredMode = Schema.RequiredMode.REQUIRED) int assessments) {
	}

	@Schema(name = "GradingPlan", description = "An assessment plan (staff only: a student or a guardian never reads one)")
	public record PlanView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicPeriodId, UUID gradingSchemeId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PlanStatus status, Instant lockedAt,
			@Schema(description = "The weights added up (a plan can be activated at exactly 100)", requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal weightTotal,
			@Schema(description = "The marklist of the plan's subject and period, when one was opened") UUID marklistId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ComponentView> components,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version) {
	}

	@Schema(name = "GradingComponentLinkRequest", description = "Puts an assessment into a component of its subject's plan (or takes it out: no componentId). On a LOCKED plan a reasonCode is required")
	public record ComponentLinkRequest(UUID componentId, PlanChangeReason reasonCode) {
	}

	// --- marklists -----------------------------------------------------------------------------------

	@Schema(name = "GradingMarklistOpenRequest", description = "Opens the marklist of a subject in an academic period of the class (its plan must be ACTIVE or LOCKED)")
	public record MarklistOpenRequest(@NotNull(message = "validation.required") UUID subjectId,
			@NotNull(message = "validation.required") UUID academicPeriodId) {
	}

	@Schema(name = "GradingMarklistReopenRequest", description = "Sends a submitted or approved marklist back to the teacher; the reason is a code kept in the audit log and the marklist")
	public record MarklistReopenRequest(@NotNull(message = "validation.required") ReopenReason reasonCode) {
	}

	@Schema(name = "GradingMarklist", description = "The workflow of one subject's marks in a class and period (staff only)")
	public record MarklistView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID planId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) MarklistStatus status, UUID submittedBy, Instant submittedAt, UUID approvedBy,
			Instant approvedAt, Instant publishedAt, ReopenReason reopenReasonCode,
			@Schema(description = "The school requires approval before publication (grading.marklist_approval_required)", requiredMode = Schema.RequiredMode.REQUIRED) boolean approvalRequired,
			@Schema(description = "What the caller may do next with this marklist, for buttons (the API decides again)", requiredMode = Schema.RequiredMode.REQUIRED) MarklistCapabilities can,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version) {
	}

	@Schema(name = "GradingMarklistCapabilities")
	public record MarklistCapabilities(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean submit,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean approve,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean publish,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean reopen,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean unpublish,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean requestAmendment) {
	}

	@Schema(name = "GradingMarklistComponentScore", description = "A student's standing in one component: the percentage of the marks that count (drop-lowest applied) and the marks of the component's maximum")
	public record ComponentScore(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID componentId, BigDecimal percent, BigDecimal marks,
			@Schema(description = "Marks of the component that count (after excused, absent and drop-lowest)", requiredMode = Schema.RequiredMode.REQUIRED) int counted) {
	}

	@Schema(name = "GradingMarklistRow", description = "One student of the marklist: the components, the period grade and its label")
	public record MarklistRow(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ComponentScore> components, BigDecimal computedScore, BigDecimal finalScore,
			@Schema(description = "The score that counts: the override, else the computed one") BigDecimal score, String gradeLabel, UUID periodGradeId,
			GradingModels.GradeStatus periodGradeStatus) {
		@Override
		public String toString() {
			return "MarklistRow[redacted]";
		}
	}

	@Schema(name = "GradingMarklistSheet", description = "The marklist of a subject: the plan, the ACTIVE students of the class and one row each")
	public record MarklistSheet(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) MarklistView marklist,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PlanView plan,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<GradebookStudent> students,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<MarklistRow> rows) {
	}

	@Schema(name = "GradingStatisticsBucket", description = "Students whose score lies from the lower bound up to (excluding) the upper bound; the last bucket includes 100")
	public record StatisticsBucket(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int from,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int to, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int students) {
	}

	@Schema(name = "GradingSubjectStatistics", description = "Numbers about a subject's period scores in a class: no name and no student id (staff only)")
	public record SubjectStatistics(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID marklistId,
			@Schema(description = "Students with a score", requiredMode = Schema.RequiredMode.REQUIRED) int students, BigDecimal mean, BigDecimal median,
			BigDecimal lowest, BigDecimal highest,
			@Schema(description = "The percentage from which a student passes (setting grading.pass_percent)", requiredMode = Schema.RequiredMode.REQUIRED) int passPercent,
			@Schema(description = "Percent of the students with a score who passed") BigDecimal passRate,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<StatisticsBucket> distribution) {
	}

	// --- amendments -----------------------------------------------------------------------------------

	@Schema(name = "GradingAmendmentRequest", description = """
			Proposes a change of a published result: RESULT changes the student's mark of one assessment of the marklist (assessmentId), \
			PERIOD_GRADE the period score (an override). Somebody else (a holder of school.grading.approve) decides; only then is the change \
			made. The reason is a code; the note (at most 300 characters) is read by the graders of the subject only.""")
	public record AmendmentRequest(@NotNull(message = "validation.required") UUID studentId,
			@NotNull(message = "validation.required") AmendmentTarget target, UUID assessmentId,
			@NotNull(message = "validation.required") @DecimalMin("0") @Digits(integer = 5, fraction = 2) BigDecimal newScore,
			@NotNull(message = "validation.required") AmendmentReason reasonCode, @Size(max = 300, message = "validation.tooLong") String note) {
		@Override
		public String toString() {
			return "AmendmentRequest[redacted]";
		}
	}

	@Schema(name = "GradingAmendment", description = "A proposed or decided change of a published result (staff only). Old and new values and labels are filled once it is approved")
	public record AmendmentView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID marklistId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AmendmentTarget target, UUID assessmentId, UUID periodGradeId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal newScore,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AmendmentReason reasonCode, String note,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AmendmentStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID requestedBy,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant requestedAt, UUID decidedBy, Instant decidedAt, BigDecimal oldScore,
			String oldLabel, String newLabel) {
		@Override
		public String toString() {
			return "AmendmentView[redacted]";
		}
	}

	// --- period results ----------------------------------------------------------------------------------

	@Schema(name = "GradingPeriodResultsRequest", description = "A class and academic period (the class is in the path)")
	public record PeriodResultsRequest(@NotNull(message = "validation.required") UUID academicPeriodId) {
	}

	@Schema(name = "GradingPeriodResultsUnpublishRequest")
	public record PeriodResultsUnpublishRequest(@NotNull(message = "validation.required") UUID academicPeriodId,
			@NotNull(message = "validation.required") GradingModels.UnpublishReason reasonCode) {
	}

	@Schema(name = "GradingPeriodResultUpdateRequest", description = "The homeroom's words about one student and period: conduct, comment and (only for the last period of the academic year) the promotion decision. Absent fields stay; an empty text clears")
	public record PeriodResultUpdateRequest(@Size(max = 40, message = "validation.tooLong") String conductLabel,
			@Size(max = 1000, message = "validation.tooLong") String homeroomComment, PromotionDecision promotionDecision, Integer expectedVersion) {
		@Override
		public String toString() {
			return "PeriodResultUpdateRequest[redacted]";
		}
	}

	@Schema(name = "GradingPeriodResult", description = "A student's result across the subjects of a period, as the staff of the class read it. The rank and the size of the ranked group are present only while the school's rank visibility allows it and the student qualifies")
	public record PeriodResultView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId, String displayName, BigDecimal totalScore, BigDecimal averageScore,
			Integer subjectsCounted, String gradeLabel, Integer classRank, Integer classSize, Integer gradeRank, Integer gradeSize,
			String conductLabel, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PromotionDecision promotionDecision, String homeroomComment,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) GradingModels.GradeStatus status, Instant computedAt, Instant publishedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version) {
		@Override
		public String toString() {
			return "PeriodResultView[redacted]";
		}
	}

	@Schema(name = "GradingPeriodResults", description = "The results of a class in a period, in student name order (never in rank order) with the rank rule in force")
	public record PeriodResultsSheet(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RankVisibility rankVisibility,
			@Schema(description = "The last period of the class's academic year: promotion decisions are possible", requiredMode = Schema.RequiredMode.REQUIRED) boolean yearEnd,
			@Schema(description = "The caller may compute, edit and publish the results of the class", requiredMode = Schema.RequiredMode.REQUIRED) boolean canManage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PeriodResultView> results) {
	}

	@Schema(name = "GradingFamilyPeriodResult", description = "A published period result of the child. rank and classSize are present only when the school lets families see their own rank (never a list, never another child)")
	public record FamilyPeriodResult(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicPeriodId, String periodName, BigDecimal totalScore,
			BigDecimal averageScore, Integer subjectsCounted, String gradeLabel, String conductLabel,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PromotionDecision promotionDecision, String homeroomComment, Integer classRank,
			Integer classSize, Integer gradeRank, Integer gradeSize, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant publishedAt) {
		@Override
		public String toString() {
			return "FamilyPeriodResult[redacted]";
		}
	}

}
