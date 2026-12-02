package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.grading.application.QuizPaperModels.PaperAnswer;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperPair;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * <b>The only records of the quiz engine that carry an answer key to a student or a guardian</b>, served by exactly one endpoint
 * ({@code GET /schools/{school}/quizzes/{quiz}/review}) and built by exactly one service ({@link QuizReviewService}), which refuses
 * unless all three keys turn: the quiz released its answers (never before it closed), the assessment's marks are published, and the
 * child handed an attempt in. Nothing else may return a type of this class: the architecture test allows these types on that one
 * endpoint only and fails the build otherwise.
 */
public final class QuizReleasedModels {

	private QuizReleasedModels() {
	}

	@Schema(name = "QuizReleasedKey", description = "The answer key of one question, shown after release (the same fields as the teacher's key)")
	public record ReleasedKey(String optionId, List<String> optionIds, Boolean value, List<String> acceptedAnswers, Boolean caseSensitive,
			BigDecimal number, BigDecimal tolerance, List<PaperPair> pairs, List<String> order) {
		@Override
		public String toString() {
			return "ReleasedKey[redacted]";
		}
	}

	@Schema(name = "QuizReviewQuestion", description = "One question of the counted attempt, with what the child answered, the key, the points and the teacher's words")
	public record ReviewQuestion(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) QuizModels.QuestionType type,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String prompt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> options,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PaperOption> targets,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) BigDecimal points, PaperAnswer yourAnswer, ReleasedKey correctAnswer,
			Boolean correct, BigDecimal pointsAwarded, String explanation, String feedback) {
		@Override
		public String toString() {
			return "ReviewQuestion[redacted]";
		}
	}

	@Schema(name = "QuizReview", description = "The counted attempt of a child, question by question, after the quiz released its answers and the marks were published")
	public record Review(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID quizId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptNumber, Instant submittedAt, BigDecimal score, BigDecimal maxScore,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ReviewQuestion> questions) {
		@Override
		public String toString() {
			return "Review[redacted]";
		}
	}

}
