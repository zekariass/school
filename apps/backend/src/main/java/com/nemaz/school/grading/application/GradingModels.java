package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests, views and enumerations of the grading API. Every schema name starts with {@code Grading} (names are unique across
 * the OpenAPI document). Marks, comments and names of children appear only in the views that carry them to the people allowed to
 * read them; none of these records is ever logged or put into an event, an audit entry or a notification (their
 * {@code toString} is redacted where they carry text).
 */
public final class GradingModels {

	private GradingModels() {
	}

	// --- enumerations ----------------------------------------------------------------------------

	public enum SchemeType {

		PERCENTAGE, NUMERIC, LETTER, GPA, PASS_FAIL, CUSTOM

	}

	public enum RubricVisibility {

		PRIVATE, SCHOOL

	}

	/** QUIZ and ASSIGNMENT exist in the schema for the slices that wire them (M18b, M17); this slice creates the other four. */
	public enum AssessmentType {

		QUIZ, EXAM, ASSIGNMENT, PROJECT, PARTICIPATION, CUSTOM

	}

	/** DRAFT (no marks yet), OPEN (reserved for an online quiz being taken), GRADING (marks being entered), PUBLISHED (released to families). */
	public enum AssessmentStatus {

		DRAFT, OPEN, GRADING, PUBLISHED

	}

	/** DRAFT is what a teacher entered, PUBLISHED what families read; FINAL is reserved for the marklist workflow (M40). */
	public enum GradeStatus {

		DRAFT, FINAL, PUBLISHED

	}

	public enum GradingOverrideReason {

		CORRECTION, MODERATION, EXTRA_WORK, POLICY, OTHER

	}

	public enum UnpublishReason {

		ENTERED_IN_ERROR, CORRECTION, OTHER

	}

	public enum WriteOutcome {

		SAVED, UNCHANGED, CONFLICT, REJECTED

	}

	// --- capabilities ------------------------------------------------------------------------------

	@Schema(name = "GradingCapabilities", description = "What the caller may do with grading in the school, for menus (the API decides again on every call)")
	public record Capabilities(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
			@Schema(description = "Holds school.grading.manage: schemes, rubrics, any class, unpublishing", requiredMode = Schema.RequiredMode.REQUIRED) boolean canManage,
			@Schema(description = "Holds school.grading.read or manage: reads every class's marks", requiredMode = Schema.RequiredMode.REQUIRED) boolean canReadAll,
			@Schema(description = "Is an ACTIVE LEAD, CO_TEACHER or SUBJECT_TEACHER of a class of the school: the gradebook", requiredMode = Schema.RequiredMode.REQUIRED) boolean teaches,
			@Schema(description = "Is an ACTIVE student of the school: reads own published results", requiredMode = Schema.RequiredMode.REQUIRED) boolean student,
			@Schema(description = "Guards an ACTIVE student of the school (ACTIVE link, not custody-restricted, academics allowed)", requiredMode = Schema.RequiredMode.REQUIRED) boolean guardian) {
	}

	// --- schemes -------------------------------------------------------------------------------------

	@Schema(name = "GradingBandRequest", description = "One band: the label shown (A, B+, Excellent), the lowest and highest value on the scheme's scale, and optional points")
	public record BandRequest(@NotBlank(message = "validation.required") @Size(max = 40, message = "validation.tooLong") String label,
			@NotNull(message = "validation.required") @DecimalMin("0") @Digits(integer = 5, fraction = 2) BigDecimal minValue,
			@NotNull(message = "validation.required") @DecimalMin("0") @Digits(integer = 5, fraction = 2) BigDecimal maxValue,
			@DecimalMin("0") @Digits(integer = 2, fraction = 2) BigDecimal gpaValue) {
	}

	@Schema(name = "GradingSchemeRequest", description = """
			A grading scheme of the school: a name, a type, the scale of its bands (maxValue, default 100: a mark is scaled to it, so 34 of 40 is \
			85 on a scale of 100) and its bands. A value belongs to the band with the highest minimum at or below it; bands never overlap. \
			makeDefault makes it the school's default scheme.""")
	public record SchemeRequest(@NotBlank(message = "validation.required") @Size(max = 120, message = "validation.tooLong") String name,
			@NotNull(message = "validation.required") SchemeType schemeType,
			@DecimalMin("0.01") @Digits(integer = 5, fraction = 2) BigDecimal maxValue,
			@Size(max = 40) List<@Valid BandRequest> bands, Boolean makeDefault,
			@Schema(description = "Decimals a computed period score keeps (0 to 2, default 2) (M40)") @jakarta.validation.constraints.Min(0) @jakarta.validation.constraints.Max(2) Integer roundingPlaces,
			@Schema(description = "How a computed period score is rounded (default HALF_UP) (M40)") MarklistModels.SchemeRounding roundingMode) {
	}

	@Schema(name = "GradingSchemeCopyRequest", description = "Copies a country template into a scheme of the school; name defaults to the template's")
	public record SchemeCopyRequest(@Size(max = 120, message = "validation.tooLong") String name) {
	}

	@Schema(name = "GradingBand")
	public record BandView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal minValue,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal maxValue, BigDecimal gpaValue,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sortOrder) {
	}

	@Schema(name = "GradingScheme")
	public record SchemeView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) SchemeType schemeType,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal maxValue,
			@Schema(description = "The school's default scheme (or the country's default template): used when an assessment names none", requiredMode = Schema.RequiredMode.REQUIRED) boolean defaultScheme,
			@Schema(description = "A country template (read only; copy it to change it)", requiredMode = Schema.RequiredMode.REQUIRED) boolean template,
			@Schema(description = "The country of a template") String countryCode, UUID copiedFromId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<BandView> bands,
			@Schema(description = "Decimals a computed period score keeps (M40; 2 when absent)") Integer roundingPlaces,
			@Schema(description = "How a computed period score is rounded (M40; HALF_UP when absent)") MarklistModels.SchemeRounding roundingMode) {
	}

	// --- rubrics ---------------------------------------------------------------------------------------

	@Schema(name = "GradingRubricLevelRequest")
	public record LevelRequest(@NotBlank(message = "validation.required") @Size(max = 80, message = "validation.tooLong") String label,
			@NotNull(message = "validation.required") @DecimalMin("0") @Digits(integer = 4, fraction = 2) BigDecimal points,
			@Size(max = 500, message = "validation.tooLong") String description) {
	}

	@Schema(name = "GradingRubricCriterionRequest")
	public record CriterionRequest(@NotBlank(message = "validation.required") @Size(max = 120, message = "validation.tooLong") String title,
			@Size(max = 500, message = "validation.tooLong") String description,
			@DecimalMin("0.01") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight,
			@NotEmpty(message = "validation.required") @Size(min = 2, max = 10) List<@Valid LevelRequest> levels) {
	}

	@Schema(name = "GradingRubricRequest", description = """
			A rubric: criteria (1 to 20), each with 2 to 10 levels worth points. The points of a mark are the level's points times the criterion's \
			weight (default 1), summed; the most a rubric can give is the sum of each criterion's best level times its weight. PRIVATE rubrics \
			are the owner's; SCHOOL rubrics may be used by every teacher of the school.""")
	public record RubricRequest(@NotBlank(message = "validation.required") @Size(max = 160, message = "validation.tooLong") String title,
			@Size(max = 1000, message = "validation.tooLong") String description, RubricVisibility visibility,
			@NotEmpty(message = "validation.required") @Size(min = 1, max = 20) List<@Valid CriterionRequest> criteria) {
	}

	@Schema(name = "GradingRubricLevel")
	public record LevelView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String label,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, String description,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sortOrder) {
	}

	@Schema(name = "GradingRubricCriterion")
	public record CriterionView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, String description,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal weight,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sortOrder,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LevelView> levels) {
	}

	@Schema(name = "GradingRubric")
	public record RubricView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, String description,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RubricVisibility visibility,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID ownerId,
			@Schema(description = "The caller owns it (and may change it)", requiredMode = Schema.RequiredMode.REQUIRED) boolean mine,
			@Schema(description = "The most points the rubric can give", requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal maxPoints,
			@Schema(description = "An assessment uses it: its criteria and levels can no longer change", requiredMode = Schema.RequiredMode.REQUIRED) boolean inUse,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CriterionView> criteria) {
	}

	// --- assessments -------------------------------------------------------------------------------------

	@Schema(name = "GradingAssessmentRequest", description = """
			An assessment of a class: an offline EXAM, a PROJECT, PARTICIPATION or a CUSTOM task (QUIZ and ASSIGNMENT are created by their own \
			modules). maxScore is required (or taken from the rubric); weight is its share in the period grade (null or 0: not counted). \
			subjectId is one of the class's subjects (none: only the class's lead and co-teachers and managers may grade it, and the period grade \
			does not count it). gradingSchemeId is a scheme of the school (none: the school's default, else the country's).""")
	public record AssessmentRequest(UUID subjectId, UUID academicPeriodId,
			@NotNull(message = "validation.required") AssessmentType assessmentType,
			@NotBlank(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String title,
			UUID gradingSchemeId, UUID rubricId,
			@DecimalMin("0.01") @Digits(integer = 5, fraction = 2) BigDecimal maxScore,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight, LocalDate assessedOn) {
	}

	@Schema(name = "GradingAssessmentUpdateRequest", description = """
			Changes an assessment that is not published; absent fields stay. The maximum, the scheme and the rubric can change only while no mark \
			is entered. weight 0 takes the assessment out of the period grade.""")
	public record AssessmentUpdateRequest(@Size(max = 200, message = "validation.tooLong") String title, UUID academicPeriodId,
			UUID gradingSchemeId, UUID rubricId, @DecimalMin("0.01") @Digits(integer = 5, fraction = 2) BigDecimal maxScore,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight, LocalDate assessedOn) {
	}

	@Schema(name = "GradingAssessmentCounts", description = "How the class stands: students of the class, marks entered, absent, excused")
	public record Counts(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int students,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int marked,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int absent,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int excused) {
	}

	@Schema(name = "GradingAssessment")
	public record AssessmentView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentType assessmentType,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, UUID gradingSchemeId, UUID rubricId, BigDecimal maxScore,
			BigDecimal weight, LocalDate assessedOn, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentStatus status,
			Instant resultsPublishedAt, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Counts counts,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version,
			@Schema(description = "The component of the subject's assessment plan the assessment belongs to (M40)") UUID assessmentPlanComponentId,
			@Schema(description = "The assignment whose marks come into this assessment") UUID assignmentId) {
	}

	@Schema(name = "GradingUnpublishRequest", description = "Takes published results back (school.grading.manage): the reason is a code, kept in the audit log")
	public record UnpublishRequest(@NotNull(message = "validation.required") UnpublishReason reasonCode) {
	}

	@Schema(name = "GradingObjectivesRequest", description = "Makes the assessment's learning objectives exactly these (empty removes them all); at most 50, from an ACTIVE curriculum version in force that the school's education system allows")
	public record ObjectivesRequest(@NotNull(message = "validation.required") @Size(max = 50) List<@NotNull UUID> objectiveIds) {
	}

	// --- results (the gradebook) -----------------------------------------------------------------------------

	@Schema(name = "GradingRubricScoreEntry", description = "The level chosen for one criterion of the assessment's rubric")
	public record RubricScoreEntry(@NotNull(message = "validation.required") UUID criterionId,
			@NotNull(message = "validation.required") UUID levelId, @Size(max = 500, message = "validation.tooLong") String comment) {
		@Override
		public String toString() {
			return "RubricScoreEntry[redacted]";
		}
	}

	@Schema(name = "GradingResultEntry", description = """
			The state of one student's result. A mark is a score from 0 to the assessment's maximum (at most two decimals), or absent, or excused, \
			or none yet (all empty: clears the mark). With a rubric the score is computed from rubricScores and must not be sent. feedback: absent = \
			unchanged, empty = cleared. expectedVersion is the version the editor saw (absent when the student had no result yet): a result that \
			changed since is a CONFLICT and nothing is overwritten.""")
	public record ResultEntry(@NotNull(message = "validation.required") UUID studentId,
			@DecimalMin("0") BigDecimal score, Boolean absent, Boolean excused,
			@Size(max = 1000, message = "validation.tooLong") String feedback, @Size(max = 20) List<@Valid RubricScoreEntry> rubricScores,
			Integer expectedVersion) {
		@Override
		public String toString() {
			return "ResultEntry[redacted]";
		}
	}

	@Schema(name = "GradingResultsRequest", description = "Up to 200 results of one assessment, saved together; each is answered on its own (a conflict or a refusal does not stop the others)")
	public record ResultsRequest(@NotEmpty(message = "validation.required") @Size(max = 200) List<@Valid ResultEntry> entries) {
		@Override
		public String toString() {
			return "ResultsRequest[redacted]";
		}
	}

	@Schema(name = "GradingRubricScore")
	public record RubricScoreView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID criterionId, String criterionTitle,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID levelId, String levelLabel,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, String comment) {
		@Override
		public String toString() {
			return "RubricScoreView[redacted]";
		}
	}

	@Schema(name = "GradingResult", description = "One student's result of one assessment, as the gradebook shows it to the people who may grade the class")
	public record ResultView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID assessmentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId, BigDecimal score, String gradeLabel,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean absent,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean excused, String feedback,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) GradeStatus status, Instant gradedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RubricScoreView> rubricScores) {
		@Override
		public String toString() {
			return "ResultView[redacted]";
		}
	}

	@Schema(name = "GradingResultOutcome", description = "What happened to one entry. SAVED and UNCHANGED carry the stored result; CONFLICT carries the result as it is now (version and all); REJECTED carries the code of the reason (grading.score_out_of_range, grading.score_invalid, grading.student_not_in_class, grading.result_invalid, grading.rubric_score_invalid)")
	public record ResultOutcome(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) WriteOutcome outcome, String code, ResultView result) {
		@Override
		public String toString() {
			return "ResultOutcome[" + this.outcome + "]";
		}
	}

	@Schema(name = "GradingResultsWritten")
	public record ResultsWritten(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ResultOutcome> outcomes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int saved, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int unchanged,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int conflicts, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rejected,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentView assessment) {
	}

	@Schema(name = "GradingAssessmentResults", description = "An assessment with the results of every ACTIVE student of its class, in roster order; a student with no result yet has none in the list")
	public record AssessmentResults(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentView assessment,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<GradebookStudent> students,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ResultView> results,
			@Schema(description = "The caller may enter marks for this assessment", requiredMode = Schema.RequiredMode.REQUIRED) boolean canWrite) {
	}

	// --- the grid ---------------------------------------------------------------------------------------------

	@Schema(name = "GradingGradebookStudent")
	public record GradebookStudent(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String displayName) {
		@Override
		public String toString() {
			return "GradebookStudent[redacted]";
		}
	}

	@Schema(name = "GradingGradebookAssessment")
	public record GradebookAssessment(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, UUID subjectId, UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentType assessmentType, BigDecimal maxScore, BigDecimal weight,
			LocalDate assessedOn, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canWrite) {
	}

	@Schema(name = "GradingGradebook", description = """
			The grid of a class: its ACTIVE students, the assessments (of one subject and period when asked; a subject teacher sees only their own \
			subjects), every result and the period grades of the same subject and period. canWrite per assessment says which columns the caller may edit.""")
	public record Gradebook(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<GradebookStudent> students,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<GradebookAssessment> assessments,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ResultView> results,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PeriodGradeView> periodGrades) {
	}

	// --- period grades --------------------------------------------------------------------------------------------

	@Schema(name = "GradingPeriodRequest", description = "A subject of a class in an academic period: the group a period grade is computed and published for")
	public record PeriodRequest(@NotNull(message = "validation.required") UUID subjectId,
			@NotNull(message = "validation.required") UUID academicPeriodId) {
	}

	@Schema(name = "GradingPeriodUnpublishRequest")
	public record PeriodUnpublishRequest(@NotNull(message = "validation.required") UUID subjectId,
			@NotNull(message = "validation.required") UUID academicPeriodId,
			@NotNull(message = "validation.required") UnpublishReason reasonCode) {
	}

	@Schema(name = "GradingOverrideRequest", description = "The teacher's own score for the period (a percentage, 0 to 100) with a reason code; the computed score stays and is recomputed, the override stays until it is taken back")
	public record OverrideRequest(@NotNull(message = "validation.required") @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal finalScore,
			@NotNull(message = "validation.required") GradingOverrideReason reasonCode, Integer expectedVersion) {
		@Override
		public String toString() {
			return "OverrideRequest[redacted]";
		}
	}

	@Schema(name = "GradingPeriodCommentRequest", description = "The teacher's comment on the period line (empty clears it)")
	public record PeriodCommentRequest(@NotNull(message = "validation.required") @Size(max = 1000, message = "validation.tooLong") String teacherComment) {
		@Override
		public String toString() {
			return "PeriodCommentRequest[redacted]";
		}
	}

	@Schema(name = "GradingPeriodGrade", description = "A student's line for a subject and period: computed score, the teacher's override, the label of the score that counts")
	public record PeriodGradeView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicPeriodId, BigDecimal computedScore, BigDecimal finalScore,
			@Schema(description = "The score that counts: the override, else the computed one") BigDecimal score, String gradeLabel,
			String teacherComment, GradingOverrideReason overrideReasonCode,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) GradeStatus status, Instant publishedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version) {
		@Override
		public String toString() {
			return "PeriodGradeView[redacted]";
		}
	}

	@Schema(name = "GradingPeriodComputed", description = "The result of a computation: the lines (every ACTIVE student of the class) and how many assessments counted")
	public record PeriodComputed(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int countedAssessments,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PeriodGradeView> periodGrades) {
	}

	// --- what families read ------------------------------------------------------------------------------------------

	@Schema(name = "GradingFamilyRubricScore")
	public record FamilyRubricScore(String criterionTitle, String levelLabel,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, String comment) {
		@Override
		public String toString() {
			return "FamilyRubricScore[redacted]";
		}
	}

	@Schema(name = "GradingFamilyResult", description = "A published result of the child (never a classmate's, never an average or a rank)")
	public record FamilyResult(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID assessmentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className, UUID subjectId, String subjectName,
			UUID academicPeriodId, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) AssessmentType assessmentType,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, LocalDate assessedOn, BigDecimal maxScore, BigDecimal score,
			String gradeLabel, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean absent,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean excused, String feedback,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant publishedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<FamilyRubricScore> rubricScores) {
		@Override
		public String toString() {
			return "FamilyResult[redacted]";
		}
	}

	@Schema(name = "GradingFamilyPeriodGrade", description = "A published period line of the child: the score that counts and its label")
	public record FamilyPeriodGrade(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, String subjectName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicPeriodId, String periodName, BigDecimal score,
			String gradeLabel, String teacherComment, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant publishedAt) {
		@Override
		public String toString() {
			return "FamilyPeriodGrade[redacted]";
		}
	}

}
