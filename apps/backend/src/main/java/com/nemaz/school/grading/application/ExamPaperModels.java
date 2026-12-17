package com.nemaz.school.grading.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswerEntry;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAttemptStatus;
import com.nemaz.school.grading.application.QuizPaperModels.PaperQuestion;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSavedAnswer;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * <b>Everything a student sends and receives while sitting an online exam</b> (M42). It is part of the same answer-secrecy boundary
 * as {@link QuizPaperModels}: the questions are that class's records, nothing here says anything about a solution, and no property
 * is opaque. {@code QuizSecrecyArchitectureTest} walks every type of the student's exam controller.
 */
public final class ExamPaperModels {

	/** The shape of the random key a device generates once and sends with every exam request. */
	static final String DEVICE_KEY = "^[A-Za-z0-9_-]{16,100}$";

	private static final String DEVICE_KEY_HELP = "A random value of 16 to 100 letters, digits, - or _ that the device generates once and keeps for the exam; it binds the attempt to this device";

	private static final String ATTEMPT_ID_HELP = "Optional: the attempt the screen is showing (ExamSession.attemptId). When it is sent and is not the caller's attempt at this sitting, the request is 409 exam.attempt_changed and nothing is written";

	private ExamPaperModels() {
	}

	@Schema(name = "ExamState", description = "SCHEDULED (not open yet), OPEN or CLOSED")
	public enum ExamState {

		SCHEDULED, OPEN, CLOSED

	}

	@Schema(name = "ExamMyAttempt", description = "The caller's own attempt at the exam")
	public enum ExamMyAttempt {

		NOT_STARTED, IN_PROGRESS, SUBMITTED

	}

	@Schema(name = "ExamCard", description = """
			An online exam of one of the student's classes: when it is, how long the student has (their own time) and where they stand. \
			Nothing of its questions. timeZone is the school's, to show opensAt and closesAt in.""")
	public record ExamCard(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sittingId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, String subjectName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamState state,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant opensAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant closesAt,
			@Schema(description = "Minutes from the caller's start", requiredMode = Schema.RequiredMode.REQUIRED) int durationMinutes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean accessCodeRequired,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean singleDevice,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamMyAttempt attempt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canStart,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime) {
	}

	@Schema(name = "ExamStartRequest", description = "Starts the caller's attempt, or resumes it. accessCode is needed to start and to move to another device when the exam has one")
	public record ExamStartRequest(
			@Schema(description = DEVICE_KEY_HELP) @NotNull(message = "validation.required") @Pattern(regexp = DEVICE_KEY, message = "validation.invalid") String deviceKey,
			@Size(max = 20, message = "validation.tooLong") String accessCode,
			@Schema(description = ATTEMPT_ID_HELP) UUID attemptId) {
		@Override
		public String toString() {
			return "ExamStartRequest[redacted]";
		}
	}

	@Schema(name = "ExamSession", description = """
			The caller's attempt at an exam. deadlineAt and serverTime are the server's clock: count down from them, the device clock decides \
			nothing. Questions are read one page at a time. lastSequence is the number of the last save that was applied: the next save \
			uses a higher one.""")
	public record ExamSession(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sittingId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title, String instructions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PaperAttemptStatus status,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant startedAt, Instant deadlineAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime, Instant submittedAt, Boolean autoSubmitted,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int answeredCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int pageCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionsPerPage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int lastSequence) {
	}

	@Schema(name = "ExamPageRequest", description = "One page of the caller's paper (0 is the first)")
	public record ExamPageRequest(
			@Schema(description = DEVICE_KEY_HELP) @NotNull(message = "validation.required") @Pattern(regexp = DEVICE_KEY, message = "validation.invalid") String deviceKey,
			@Min(0) @Max(100) int page) {
		@Override
		public String toString() {
			return "ExamPageRequest[redacted]";
		}
	}

	@Schema(name = "ExamPage", description = "One question set of the caller's paper, in this attempt's own order, with what the caller already saved on it")
	public record ExamPage(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int pageCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperQuestion> questions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperSavedAnswer> answers, Instant deadlineAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime) {
		@Override
		public String toString() {
			return "ExamPage[redacted]";
		}
	}

	@Schema(name = "ExamSaveRequest", description = """
			Saves answers of the attempt in progress; each entry replaces that question's answer. sequence grows with every save of the \
			attempt: a save whose sequence was already passed (a retry, or an older request arriving late) changes nothing.""")
	public record ExamSaveRequest(
			@Schema(description = DEVICE_KEY_HELP) @NotNull(message = "validation.required") @Pattern(regexp = DEVICE_KEY, message = "validation.invalid") String deviceKey,
			@NotNull(message = "validation.required") @Min(1) @Max(1_000_000) Integer sequence,
			@NotEmpty(message = "validation.required") @Size(max = 100) List<@Valid @NotNull PaperAnswerEntry> answers,
			@Schema(description = ATTEMPT_ID_HELP) UUID attemptId) {
		@Override
		public String toString() {
			return "ExamSaveRequest[redacted]";
		}
	}

	@Schema(name = "ExamSaved", description = "How many answers were written and the server's clock; never anything about an answer. replayed: nothing was written because the sequence was already passed")
	public record ExamSaved(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int saved,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean replayed,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int lastSequence,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime, Instant deadlineAt) {
	}

	@Schema(name = "ExamSubmitRequest")
	public record ExamSubmitRequest(
			@Schema(description = DEVICE_KEY_HELP) @NotNull(message = "validation.required") @Pattern(regexp = DEVICE_KEY, message = "validation.invalid") String deviceKey,
			@Schema(description = ATTEMPT_ID_HELP) UUID attemptId) {
		@Override
		public String toString() {
			return "ExamSubmitRequest[redacted]";
		}
	}

	@Schema(name = "ExamClientSignal", description = "What the exam screen may report: the page lost or regained focus, went offline or reconnected")
	public enum ExamClientSignal {

		FOCUS_LOST, FOCUS_RETURNED, OFFLINE, RECONNECTED

	}

	@Schema(name = "ExamSignalEntry")
	public record ExamSignalEntry(@NotNull(message = "validation.required") ExamClientSignal type,
			@Schema(description = "The device's clock, for context only") Instant clientTime) {
	}

	@Schema(name = "ExamSignalsRequest", description = "Signals the exam screen noticed (also those collected while offline). They are shown to the teacher as a timeline and change nothing")
	public record ExamSignalsRequest(
			@Schema(description = DEVICE_KEY_HELP) @NotNull(message = "validation.required") @Pattern(regexp = DEVICE_KEY, message = "validation.invalid") String deviceKey,
			@NotEmpty(message = "validation.required") @Size(max = 50) List<@Valid @NotNull ExamSignalEntry> signals,
			@Schema(description = ATTEMPT_ID_HELP) UUID attemptId) {
		@Override
		public String toString() {
			return "ExamSignalsRequest[redacted]";
		}
	}

}
