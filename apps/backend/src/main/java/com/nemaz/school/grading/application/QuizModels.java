package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperPair;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The enumerations and the <b>staff</b> side of the quiz engine: authoring requests, the quiz with its answer keys, the attempts as a
 * teacher grades them. <b>Nothing in this class may be returned to a student or a guardian</b>: it carries the answer keys
 * ({@link QuizAnswerKey}, {@code QuizQuestionDetail.key}, {@code QuizAttemptDetail}). The student side is {@link QuizPaperModels} and
 * the released review is {@link QuizReleasedModels}; the architecture test fails if a type of this class is reachable from the
 * student-facing controller. Every schema name starts with {@code Quiz}. Text of children and the keys never reach a log
 * ({@code toString} of the records that carry them is redacted).
 */
public final class QuizModels {

	private QuizModels() {
	}

	// --- enumerations -------------------------------------------------------------------------------------------------

	@Schema(name = "QuizQuestionType")
	public enum QuestionType {

		SINGLE_CHOICE, MULTI_CHOICE, TRUE_FALSE, SHORT_TEXT, NUMERIC, ESSAY, MATCHING, ORDERING

	}

	/** DRAFT (being written), PUBLISHED (given to the students), ARCHIVED (reserved for practice quizzes and the question banks of M42). */
	@Schema(name = "QuizStatus")
	public enum QuizStatus {

		DRAFT, PUBLISHED, ARCHIVED

	}

	/** IN_PROGRESS, SUBMITTED (handed in or timed out, waiting for a teacher for at least one answer) and GRADED (every answer has points). */
	@Schema(name = "QuizAttemptStatus")
	public enum AttemptStatus {

		IN_PROGRESS, SUBMITTED, GRADED

	}

	/** Which attempt counts when a student took the quiz more than once. */
	@Schema(name = "QuizScoringPolicy")
	public enum ScoringPolicy {

		BEST, LAST, FIRST

	}

	/** NEVER (students never see the answers), MANUAL (a teacher releases them once the quiz is closed) or AT_CLOSE (released when the quiz closes). */
	@Schema(name = "QuizAnswersRelease")
	public enum AnswersRelease {

		NEVER, MANUAL, AT_CLOSE

	}

	// --- the answer key (staff only) -------------------------------------------------------------------------------------

	@Schema(name = "QuizAnswerKey", description = """
			The answer key of one question, typed by the question's type: SINGLE_CHOICE optionId; MULTI_CHOICE optionIds (all of them and no \
			other counts); TRUE_FALSE value; SHORT_TEXT acceptedAnswers (compared after trimming, collapsing spaces and, unless caseSensitive, \
			ignoring case); NUMERIC number and an absolute tolerance (default 0); MATCHING pairs (one per left item); ORDERING order (every \
			option id once). An ESSAY has no key. STAFF ONLY: never sent to a student or a guardian before release.""")
	public record QuizAnswerKey(@Size(max = 40) String optionId, @Size(max = 10) List<@NotNull @Size(max = 40) String> optionIds, Boolean value,
			@Size(max = 20) List<@NotNull @Size(max = 200) String> acceptedAnswers, Boolean caseSensitive,
			@Digits(integer = 12, fraction = 6) BigDecimal number, @DecimalMin("0") @Digits(integer = 12, fraction = 6) BigDecimal tolerance,
			@Size(max = 10) List<@Valid PaperPair> pairs, @Size(max = 10) List<@NotNull @Size(max = 40) String> order) {
		@Override
		public String toString() {
			return "QuizAnswerKey[redacted]";
		}
	}

	// --- authoring ---------------------------------------------------------------------------------------------------------

	@Schema(name = "QuizRequest", description = """
			A new quiz of a class: it creates the quiz and its QUIZ assessment (the gradebook column) together. subjectId is one of the class's \
			subjects (none: only the lead, the co-teachers and managers may run it); weight is its share of the period grade. timeLimitMinutes \
			(1 to 480) is per attempt; opensAt and closesAt are instants (show and pick them in the school's time zone); attemptsAllowed 1 to \
			10 (default 1); scoringPolicy BEST (default), LAST or FIRST; answersRelease NEVER, MANUAL (default) or AT_CLOSE.""")
	public record QuizRequest(@NotBlank(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String title,
			@Size(max = 4000, message = "validation.tooLong") String instructions, UUID subjectId, UUID academicPeriodId,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight, @Min(1) @Max(480) Integer timeLimitMinutes,
			@Min(1) @Max(10) Integer attemptsAllowed, Boolean shuffleQuestions, Boolean shuffleOptions, ScoringPolicy scoringPolicy,
			Instant opensAt, Instant closesAt, AnswersRelease answersRelease) {
	}

	@Schema(name = "QuizUpdateRequest", description = """
			Changes a quiz that is still a DRAFT; absent fields stay. clearTimeLimit, clearOpensAt and clearClosesAt remove those settings \
			(a time of null cannot be told from an absent one).""")
	public record QuizUpdateRequest(@Size(max = 200, message = "validation.tooLong") String title,
			@Size(max = 4000, message = "validation.tooLong") String instructions, UUID academicPeriodId,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal weight, @Min(1) @Max(480) Integer timeLimitMinutes,
			Boolean clearTimeLimit, @Min(1) @Max(10) Integer attemptsAllowed, Boolean shuffleQuestions, Boolean shuffleOptions,
			ScoringPolicy scoringPolicy, Instant opensAt, Boolean clearOpensAt, Instant closesAt, Boolean clearClosesAt,
			AnswersRelease answersRelease) {
	}

	@Schema(name = "QuizQuestionRequest", description = """
			One question. id keeps an existing question (its objectives stay); absent creates one. options: 2 to 10 for SINGLE_CHOICE, \
			MULTI_CHOICE and ORDERING, the left items for MATCHING (2 to 10); targets: the right side of MATCHING (2 to 10, at least as many \
			as options); none for the other types. An option's id is yours (letters, digits, - and _, at most 40) or assigned. key as in \
			QuizAnswerKey; an ESSAY has none. points 0.01 to 1000.""")
	public record QuizQuestionRequest(UUID id, @NotNull(message = "validation.required") QuestionType type,
			@NotBlank(message = "validation.required") @Size(max = 4000, message = "validation.tooLong") String prompt,
			@Size(max = 10) List<@Valid PaperOption> options, @Size(max = 10) List<@Valid PaperOption> targets, @Valid QuizAnswerKey key,
			@NotNull(message = "validation.required") @DecimalMin("0.01") @DecimalMax("1000") @Digits(integer = 4, fraction = 2) BigDecimal points,
			@Size(max = 4000, message = "validation.tooLong") String explanation) {
		@Override
		public String toString() {
			return "QuizQuestionRequest[redacted]";
		}
	}

	@Schema(name = "QuizQuestionsRequest", description = "Makes the quiz's questions exactly these, in this order (1 to 100). Only while the quiz is a DRAFT")
	public record QuizQuestionsRequest(@NotNull(message = "validation.required") @Size(max = 100) List<@Valid @NotNull QuizQuestionRequest> questions) {
		@Override
		public String toString() {
			return "QuizQuestionsRequest[redacted]";
		}
	}

	// --- staff views ---------------------------------------------------------------------------------------------------------

	@Schema(name = "QuizQuestionDetail", description = "A question with its answer key and explanation. STAFF ONLY")
	public record QuizQuestionDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String prompt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> options,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> targets, QuizAnswerKey key,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, String explanation,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sortOrder) {
		@Override
		public String toString() {
			return "QuizQuestionDetail[redacted]";
		}
	}

	@Schema(name = "QuizAttemptCounts", description = "Attempts so far: started, in progress, handed in and waiting for a teacher, graded")
	public record QuizAttemptCounts(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int total,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int inProgress, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int submitted,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int graded) {
	}

	@Schema(name = "QuizSummary")
	public record QuizSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID assessmentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizStatus status, Instant opensAt, Instant closesAt, Instant closedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean closed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizAttemptCounts attempts) {
	}

	@Schema(name = "QuizDetail", description = """
			A quiz of a class as its teachers read it: the settings, the state of the window, the questions with their answer keys and the \
			attempt counts. STAFF ONLY. timeZone is the school's, to show opensAt and closesAt in.""")
	public record QuizDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID assessmentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, String instructions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizStatus status, BigDecimal weight, Integer timeLimitMinutes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsAllowed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean shuffleQuestions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean shuffleOptions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ScoringPolicy scoringPolicy,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AnswersRelease answersRelease, Instant opensAt, Instant closesAt, Instant closedAt,
			Instant publishedAt, Instant answersReleasedAt,
			@Schema(description = "The window is over (closing time passed or closed by the teacher)", requiredMode = Schema.RequiredMode.REQUIRED) boolean closed,
			@Schema(description = "Students may now read their answers and the key (after publication of the marks)", requiredMode = Schema.RequiredMode.REQUIRED) boolean answersReleased,
			@Schema(description = "The assessment's status in the gradebook: DRAFT, OPEN while taken, GRADING, PUBLISHED", requiredMode = Schema.RequiredMode.REQUIRED) GradingModels.AssessmentStatus assessmentStatus,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone,
			@Schema(description = "The total of the questions' points (the assessment's maximum once opened)", requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal totalPoints,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizAttemptCounts attempts,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<QuizQuestionDetail> questions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version,
			@Schema(description = "The caller may run this quiz: change it, give it, close it and mark it (the gradebook column's own canWrite is false while the quiz is being taken)", requiredMode = Schema.RequiredMode.REQUIRED) boolean canWrite) {
		@Override
		public String toString() {
			return "QuizDetail[redacted]";
		}
	}

	// --- attempts as a teacher reads and grades them -------------------------------------------------------------------

	@Schema(name = "QuizAttemptSummary", description = "One attempt in the list of a quiz. pendingGrading counts the answers waiting for a teacher")
	public record QuizAttemptSummary(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId, String studentName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptNumber,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) AttemptStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant startedAt, Instant submittedAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean autoSubmitted, BigDecimal score, BigDecimal maxScore,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int pendingGrading,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version) {
	}

	@Schema(name = "QuizAttemptAnswerDetail", description = "One question of an attempt: the answer, the machine's verdict and the points. STAFF ONLY (it carries the key)")
	public record QuizAttemptAnswerDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID questionId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String prompt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> options,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> targets, QuizAnswerKey key, String explanation,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, PaperAnswer answer, Boolean isCorrect, BigDecimal pointsAwarded,
			String feedback, @Schema(description = "A teacher decided the points", requiredMode = Schema.RequiredMode.REQUIRED) boolean gradedByTeacher,
			@Schema(description = "Waiting for a teacher (an essay with text)", requiredMode = Schema.RequiredMode.REQUIRED) boolean needsGrading) {
		@Override
		public String toString() {
			return "QuizAttemptAnswerDetail[redacted]";
		}
	}

	@Schema(name = "QuizAttemptDetail", description = "An attempt with every answer, as the teachers who grade the quiz read it. STAFF ONLY")
	public record QuizAttemptDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizAttemptSummary attempt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<QuizAttemptAnswerDetail> answers) {
		@Override
		public String toString() {
			return "QuizAttemptDetail[redacted]";
		}
	}

	@Schema(name = "QuizGradeEntry", description = "The points a teacher gives to one answer (0 to the question's points, at most two decimals) and optional feedback (absent: unchanged, empty: cleared)")
	public record QuizGradeEntry(@NotNull(message = "validation.required") UUID questionId,
			@NotNull(message = "validation.required") @DecimalMin("0") @Digits(integer = 4, fraction = 2) BigDecimal pointsAwarded,
			@Size(max = 2000, message = "validation.tooLong") String feedback) {
		@Override
		public String toString() {
			return "QuizGradeEntry[redacted]";
		}
	}

	@Schema(name = "QuizGradeRequest", description = "Grades answers of a handed-in attempt (any question type: the machine's points can be corrected). expectedVersion is the attempt's version the teacher saw: a changed attempt is 409 quiz.attempt_changed")
	public record QuizGradeRequest(@NotNull(message = "validation.required") @Size(min = 1, max = 100) List<@Valid @NotNull QuizGradeEntry> grades,
			@NotNull(message = "validation.required") Integer expectedVersion) {
		@Override
		public String toString() {
			return "QuizGradeRequest[redacted]";
		}
	}

	@Schema(name = "QuizTransferResult", description = """
			The scores copied into the gradebook column of the quiz: how many students got a mark (saved), already had that mark (unchanged), \
			could not be written (conflicts: the result changed meanwhile; rejected: for example a student who left the class) and how many \
			students took the quiz but have no counted attempt yet.""")
	public record QuizTransferResult(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int saved, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int unchanged,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int conflicts, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int rejected,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) GradingModels.AssessmentStatus assessmentStatus) {
	}

}
