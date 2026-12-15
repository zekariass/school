package com.nemaz.school.grading.application;

import java.time.Instant;
import java.util.UUID;

import com.nemaz.school.grading.application.ExamPaperModels.ExamState;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * <b>What a guardian reads of a child's online exams</b> (M42 follow-up). Part of the answer-secrecy boundary: facts about the exam
 * (title, time, state, whether the child handed in) and two flags that say whether the quiz engine's own released views are open; never
 * a question, a solution, an access code, a network, a device, a signal, an accommodation, a point or a mark. The marks and the review are
 * read from {@code GET /grading/results} and the quiz review, under their own rules (published, released). No property is opaque.
 * {@code QuizSecrecyArchitectureTest} walks every type of the family exam controller.
 */
public final class ExamFamilyModels {

	private ExamFamilyModels() {
	}

	@Schema(name = "FamilyExamAttempt", description = "Whether the child sat the exam: NOT_STARTED, STARTED (still writing) or HANDED_IN (including an attempt the clock ended)")
	public enum FamilyExamAttempt {

		NOT_STARTED, STARTED, HANDED_IN

	}

	@Schema(name = "FamilyExamCard", description = """
			An online exam of one of the child's classes: when it is, its length and whether the child sat it. Nothing of its questions. \
			resultsPublished and reviewAvailable only say that the quiz engine's released views are open (read them there); timeZone is the \
			class's, to show opensAt and closesAt in.""")
	public record FamilyExamCard(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID sittingId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, UUID subjectId, String subjectName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ExamState state,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant opensAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant closesAt,
			@Schema(description = "Minutes a student has from their start (the school's standard time, never an individual allowance)", requiredMode = Schema.RequiredMode.REQUIRED) int durationMinutes,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) FamilyExamAttempt attempt,
			@Schema(description = "The marks of this exam were published (read them in the child's results)", requiredMode = Schema.RequiredMode.REQUIRED) boolean resultsPublished,
			@Schema(description = "The school released the answers and the child handed in (read them in the quiz review)", requiredMode = Schema.RequiredMode.REQUIRED) boolean reviewAvailable,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant serverTime) {
	}

}
