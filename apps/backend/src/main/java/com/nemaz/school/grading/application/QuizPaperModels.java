package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * <b>Everything a student or a guardian can receive from the quiz engine before the answers are released</b>, and the value types
 * that are safe to share (an option, an answer a student wrote). This class is the answer-secrecy boundary:
 * <ul>
 * <li>nothing here has a correct answer, a per-option correctness, an explanation, a tolerance, an accepted text, a rubric or any
 * other part of the answer key; the type of a question and its options are all a student needs to answer it;</li>
 * <li>there is no {@code Map}, {@code Object} or JSON node in a student-facing record: every property is typed, so no key can
 * travel inside an opaque value;</li>
 * <li>the answer key is stored in its own column, in its own record ({@link QuizModels.QuizAnswerKey}) which no class of this
 * file mentions, and the queries that build these records ({@link QuizPaperQueries}) do not select it.</li>
 * </ul>
 * {@code QuizSecrecyArchitectureTest} walks every type reachable from the student-facing controller and fails the build if any has a
 * property whose name says correct, explanation, solution, key, accepted or tolerance, except the one reviewed endpoint that serves
 * {@link QuizReleasedModels} after release.
 */
public final class QuizPaperModels {

	private QuizPaperModels() {
	}

	// --- value types shared with the staff views (typed, no secrets) -----------------------------------------------------

	@Schema(name = "QuizOption", description = "A choice, a left item, a right target or an item to put in order: an id and its text, never whether it is right")
	public record PaperOption(@NotNull(message = "validation.required") @Size(min = 1, max = 40, message = "validation.tooLong") String id,
			@NotNull(message = "validation.required") @Size(min = 1, max = 500, message = "validation.tooLong") String text) {
	}

	@Schema(name = "QuizPair", description = "One left item matched to one right target")
	public record PaperPair(@NotNull(message = "validation.required") @Size(min = 1, max = 40) String leftId,
			@NotNull(message = "validation.required") @Size(min = 1, max = 40) String rightId) {
	}

	@Schema(name = "QuizAnswer", description = """
			What a student answered, typed by the question: SINGLE_CHOICE optionId; MULTI_CHOICE optionIds; TRUE_FALSE value; SHORT_TEXT and \
			ESSAY text; NUMERIC number; MATCHING pairs; ORDERING order (the option ids, first to last). Fields that do not belong to the \
			question's type must be absent.""")
	public record PaperAnswer(@Size(max = 40) String optionId, @Size(max = 10) List<@NotNull @Size(max = 40) String> optionIds, Boolean value,
			@Size(max = 10000, message = "validation.tooLong") String text, BigDecimal number, @Size(max = 10) List<@Valid PaperPair> pairs,
			@Size(max = 10) List<@NotNull @Size(max = 40) String> order) {

		/** The text of an answer is the student's own words: never printed in a log. */
		@Override
		public String toString() {
			return "PaperAnswer[redacted]";
		}

	}

	// --- the paper of an attempt (while it is in progress) -----------------------------------------------------------------

	@Schema(name = "QuizPaperQuestion", description = "One question as the student sees it, in the order of this attempt (shuffled by the attempt's seed when the quiz shuffles)")
	public record PaperQuestion(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizModels.QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String prompt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points,
			@Schema(description = "The choices (SINGLE_CHOICE, MULTI_CHOICE), the left items (MATCHING) or the items to order (ORDERING; always shuffled)", requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> options,
			@Schema(description = "The right targets of a MATCHING question (always shuffled); empty for the other types", requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> targets) {
		@Override
		public String toString() {
			return "PaperQuestion[redacted]";
		}
	}

	@Schema(name = "QuizSavedAnswer", description = "The answer the student saved for one question of an attempt in progress")
	public record PaperSavedAnswer(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID questionId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PaperAnswer answer) {
	}

	@Schema(name = "QuizPaperAttemptStatus", description = "What a student may know about the stage of an attempt: it is in progress or handed in. Whether it is graded, and how, is not told")
	public enum PaperAttemptStatus {

		IN_PROGRESS, SUBMITTED

	}

	@Schema(name = "QuizAttemptPaper", description = """
			An attempt of the caller. While it is IN_PROGRESS it carries the paper (questions without any answer key) and the answers saved so \
			far; once it is SUBMITTED it carries neither (the marks are released with the assessment, the answers after the quiz releases them). \
			deadlineAt and serverTime are the server's clock: show the countdown from them, the device clock decides nothing.""")
	public record PaperAttempt(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, String instructions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptNumber,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PaperAttemptStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant startedAt,
			@Schema(description = "The last moment an answer is accepted (the quiz's closing time or the time limit, whichever is first); absent when there is none") Instant deadlineAt,
			@Schema(description = "The server's clock when this was answered", requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime,
			Instant submittedAt, @Schema(description = "The attempt ended because time ran out, not because the student handed it in") Boolean autoSubmitted,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperQuestion> questions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperSavedAnswer> answers) {
		@Override
		public String toString() {
			return "PaperAttempt[redacted]";
		}
	}

	// --- requests ---------------------------------------------------------------------------------------------------------

	@Schema(name = "QuizStartRequest", description = "Starts an attempt. clientOpId makes it idempotent: the same id again returns the attempt that already exists")
	public record PaperStartRequest(@NotNull(message = "validation.required") UUID clientOpId) {
	}

	@Schema(name = "QuizAnswerEntry", description = "The answer to one question; an empty answer (no field set) clears it")
	public record PaperAnswerEntry(@NotNull(message = "validation.required") UUID questionId, @Valid PaperAnswer answer) {
		@Override
		public String toString() {
			return "PaperAnswerEntry[redacted]";
		}
	}

	@Schema(name = "QuizSaveRequest", description = """
			Saves the answers of an attempt in progress (up to 100 questions; each entry replaces that question's saved answer). clientOpId makes a \
			retry harmless: the last request that was applied, sent again, changes nothing. Send one save at a time and wait for its answer before \
			the next.""")
	public record PaperSaveRequest(@NotNull(message = "validation.required") UUID clientOpId,
			@NotEmpty(message = "validation.required") @Size(max = 100) List<@Valid @NotNull PaperAnswerEntry> answers) {
		@Override
		public String toString() {
			return "PaperSaveRequest[redacted]";
		}
	}

	@Schema(name = "QuizSaved", description = "The answer to a save: how many answers were written and the server's clock and deadline (never a verdict on any answer). replayed: this request had been applied already")
	public record PaperSaved(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int saved, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean replayed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime, Instant deadlineAt) {
	}

	// --- what a student or a guardian sees of the quizzes of a class ---------------------------------------------------

	@Schema(name = "QuizCardState", description = "NOT_OPEN (the window has not begun), OPEN (a student may start or continue) or CLOSED")
	public enum CardState {

		NOT_OPEN, OPEN, CLOSED

	}

	@Schema(name = "QuizCard", description = """
			A quiz as a student (or, for resultsPublished quizzes only, a guardian) sees it in a list: the window, the time limit and how many \
			attempts are used. Nothing of its questions.""")
	public record PaperCard(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, String subjectName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) CardState state, Instant opensAt, Instant closesAt,
			@Schema(description = "Minutes; absent when there is no limit") Integer timeLimitMinutes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsAllowed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsUsed,
			@Schema(description = "The attempt in progress, if any (continue it with GET attempt)") UUID inProgressAttemptId,
			@Schema(description = "The caller is the student and may start an attempt now", requiredMode = Schema.RequiredMode.REQUIRED) boolean canStart,
			@Schema(description = "The marks of the quiz were published to families", requiredMode = Schema.RequiredMode.REQUIRED) boolean resultsPublished,
			@Schema(description = "GET review answers: the marks are published, the quiz released its answers and the child handed an attempt in", requiredMode = Schema.RequiredMode.REQUIRED) boolean reviewAvailable,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime) {
	}

}
