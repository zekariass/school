package com.nemaz.school.grading.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The staff side of online exams (M42): scheduling a sitting, access codes, accommodations, the live status, the integrity timeline
 * and the grading queue. Nothing of it is returned to a student or a guardian.
 */
public final class ExamModels {

	private ExamModels() {
	}

	@Schema(name = "ExamResultsRelease", description = "When students may see their answers and the solutions, always only once the marks are published too: NEVER, MANUAL (a teacher releases them after the exam) or AFTER_CLOSE")
	public enum ResultsRelease {

		NEVER, MANUAL, AFTER_CLOSE

	}

	@Schema(name = "ExamReasonCode", description = "Why a learner has extra time: a code only, never a diagnosis")
	public enum ReasonCode {

		LEARNING_SUPPORT, LANGUAGE_SUPPORT, ACCESS_NEED, OTHER

	}

	@Schema(name = "ExamSittingRequest", description = """
			Schedules a quiz as an online exam (or replaces the schedule before it opens). Each student has one attempt of \
			durationMinutes from their own start, never past closesAt. allowedNetworks (addresses or CIDR ranges of the school's \
			network; IPv4 prefix 8 to 32, IPv6 16 to 128) restricts where it may be taken from. Defaults: graceSeconds 10, \
			singleDevice, shuffleQuestions and shuffleOptions true, resultsRelease MANUAL, questionsPerPage 5.""")
	public record SittingRequest(@NotNull(message = "validation.required") Instant opensAt, @NotNull(message = "validation.required") Instant closesAt,
			@NotNull(message = "validation.required") @Min(1) @Max(480) Integer durationMinutes, @Min(0) @Max(60) Integer graceSeconds, Boolean singleDevice,
			Boolean shuffleQuestions, Boolean shuffleOptions, ResultsRelease resultsRelease, @Min(1) @Max(50) Integer questionsPerPage,
			@Size(max = 20) List<@NotNull @Size(max = 49, message = "validation.tooLong") String> allowedNetworks) {
	}

	@Schema(name = "ExamSittingDetail", description = "The sitting of a quiz as the teachers read it. The access code is never returned here; accessCodeSet says there is one")
	public record SittingDetail(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID assessmentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant opensAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant closesAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int durationMinutes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int graceSeconds,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean singleDevice,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean shuffleQuestions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean shuffleOptions,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ResultsRelease resultsRelease,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionsPerPage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> allowedNetworks,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean accessCodeSet,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamPaperModels.ExamState state,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone,
			@Schema(description = "The caller may change this sitting", requiredMode = Schema.RequiredMode.REQUIRED) boolean canManage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int version) {
	}

	@Schema(name = "ExamAccessCode", description = "The code to read out in the room, returned once; only a digest is kept. Making a new one replaces it")
	public record AccessCode(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code) {
		@Override
		public String toString() {
			return "AccessCode[redacted]";
		}
	}

	@Schema(name = "ExamAccommodationRequest", description = "Extra time for one student, as a percentage of the exam's duration (1 to 100) with a reason code. The exam's window must be long enough to give it")
	public record AccommodationRequest(@NotNull(message = "validation.required") @Min(1) @Max(100) Integer extraTimePct,
			@NotNull(message = "validation.required") ReasonCode reasonCode) {
		@Override
		public String toString() {
			return "AccommodationRequest[redacted]";
		}
	}

	@Schema(name = "ExamCapabilities", description = "What online exams offer the caller in one school, for menus and links. Everything is false while the features are off")
	public record Capabilities(@Schema(description = "The school has grading and exams on", requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
			@Schema(description = "The caller may open the school's question banks", requiredMode = Schema.RequiredMode.REQUIRED) boolean questionBanks,
			@Schema(description = "The caller is a student whose own exam list is not empty", requiredMode = Schema.RequiredMode.REQUIRED) boolean hasExams) {
	}

	@Schema(name = "ExamQuizCapabilities", description = "What the caller may do with online exams and question banks on one quiz they grade")
	public record QuizCapabilities(@Schema(description = "The school has grading and exams on", requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
			@Schema(description = "The quiz has a sitting to read", requiredMode = Schema.RequiredMode.REQUIRED) boolean scheduled,
			@Schema(description = "The caller may schedule a sitting for this quiz (its questions are checked when scheduling)", requiredMode = Schema.RequiredMode.REQUIRED) boolean canSchedule,
			@Schema(description = "The caller may copy questions from banks into this quiz", requiredMode = Schema.RequiredMode.REQUIRED) boolean canCompose) {
	}

	@Schema(name = "ExamAccommodation")
	public record Accommodation(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId, String studentName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int extraTimePct,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReasonCode reasonCode,
			@Schema(description = "The caller may remove this extra time (not once the student has started)", requiredMode = Schema.RequiredMode.REQUIRED) boolean canRemove) {
		@Override
		public String toString() {
			return "Accommodation[redacted]";
		}
	}

	@Schema(name = "ExamStudentState", description = "NOT_STARTED, IN_PROGRESS, SUBMITTED (waiting for a teacher) or GRADED")
	public enum StudentState {

		NOT_STARTED, IN_PROGRESS, SUBMITTED, GRADED

	}

	@Schema(name = "ExamSignalCounts", description = "How often each signal was recorded: context for a conversation, never a verdict and never a penalty")
	public record SignalCounts(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int focusLost,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int offline,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int deviceChanged,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int lateSubmitRefused) {
	}

	@Schema(name = "ExamStudentStatus")
	public record StudentStatus(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId, String studentName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) StudentState state, UUID attemptId, Instant startedAt, Instant submittedAt, Instant deadlineAt,
			Boolean autoSubmitted, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int answeredCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) SignalCounts signals) {
	}

	@Schema(name = "ExamLiveStatus", description = "Where every student of the class stands in the exam, by name. Poll it while the exam runs")
	public record LiveStatus(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamPaperModels.ExamState state,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int questionCount,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<StudentStatus> students,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime) {
	}

	@Schema(name = "ExamSignalType")
	public enum SignalType {

		FOCUS_LOST, FOCUS_RETURNED, OFFLINE, RECONNECTED, DEVICE_CHANGED, LATE_SUBMIT_REFUSED

	}

	@Schema(name = "ExamSignal", description = "One signal: occurredAt is the server's clock when it was recorded, clientTime what the device said")
	public record Signal(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) SignalType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant occurredAt, Instant clientTime) {
	}

	@Schema(name = "ExamTimeline", description = "The signals of one attempt, oldest first: context for a conversation, never a verdict and never a penalty")
	public record Timeline(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Signal> signals) {
	}

	@Schema(name = "ExamGradingItem", description = """
			An answer for a teacher to look at: an essay waiting for points (needsGrading), or a short text the machine did not accept. Read \
			and grade it through the attempt of the quiz (attemptVersion is that attempt's expectedVersion).""")
	public record GradingItem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID studentId, String studentName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID questionId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizModels.QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean needsGrading,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptVersion) {
	}

}
