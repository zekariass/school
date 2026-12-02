package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.QuizAttemptService;
import com.nemaz.school.grading.application.QuizPaperModels.PaperAttempt;
import com.nemaz.school.grading.application.QuizPaperModels.PaperCard;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSaveRequest;
import com.nemaz.school.grading.application.QuizPaperModels.PaperSaved;
import com.nemaz.school.grading.application.QuizPaperModels.PaperStartRequest;
import com.nemaz.school.grading.application.QuizReleasedModels.Review;
import com.nemaz.school.grading.application.QuizReviewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * <b>Student and guardian side</b> of the quiz engine (M18b). <b>Answer secrecy:</b> every response of this controller is built from
 * {@code QuizPaperModels}, which has no answer key, no per-option correctness, no explanation, no points and no verdict, except the one
 * endpoint {@code review}, whose type ({@code QuizReleasedModels.Review}) is served only after the quiz released its answers, its
 * marks were published and the child handed an attempt in (see {@code QuizReviewService}). {@code QuizSecrecyArchitectureTest}
 * enforces this on every type reachable from here.
 * <p>
 * Only the student starts, saves and submits; a guardian (an ACTIVE, unrestricted link that allows academics) passes
 * {@code studentId} to read the child's list of quizzes whose marks are published and the child's review. A quiz or an attempt that
 * is not the caller's is 404.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/quizzes")
@Tag(name = "quizzes")
public class QuizAttemptController {

	private final QuizAttemptService attempts;

	private final QuizReviewService reviews;

	QuizAttemptController(QuizAttemptService attempts, QuizReviewService reviews) {
		this.attempts = attempts;
		this.reviews = reviews;
	}

	@GetMapping
	@Operation(operationId = "listMyQuizzes",
			summary = "The quizzes given to the child's classes: the window, the time limit, the attempts used and whether the student may start. A student reads their own; a guardian passes studentId and sees only quizzes whose marks are published. 404 grading.student_not_found; 400 grading.student_required")
	public CursorPage<PaperCard> list(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.attempts.cards(CurrentUser.require(), schoolId, studentId, cursor, limit);
	}

	@PostMapping("/{quizId}/attempts")
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "startQuizAttempt",
			summary = "Starts an attempt (the student only), or returns the one in progress or the one this clientOpId already started (no Idempotency-Key header). The server computes the deadline. 409 quiz.not_open_yet / quiz.closed / quiz.attempts_exhausted; 404 quiz.not_found")
	public PaperAttempt start(@PathVariable UUID schoolId, @PathVariable UUID quizId, @Valid @RequestBody PaperStartRequest r) {
		return this.attempts.start(CurrentUser.require(), schoolId, quizId, r);
	}

	@GetMapping("/{quizId}/attempts/{attemptId}")
	@Operation(operationId = "getMyQuizAttempt",
			summary = "The caller's own attempt: with the paper and the saved answers while it is in progress (an attempt whose time is over is ended first), its state afterwards. 404 quiz.attempt_not_found")
	public PaperAttempt get(@PathVariable UUID schoolId, @PathVariable UUID quizId, @PathVariable UUID attemptId) {
		return this.attempts.get(CurrentUser.require(), schoolId, quizId, attemptId);
	}

	@PutMapping("/{quizId}/attempts/{attemptId}/answers")
	@Operation(operationId = "saveQuizAnswers",
			summary = "Saves answers of an attempt in progress (idempotent by clientOpId; the answer says only how many were written and the server's clock). After the deadline the attempt ends with what was saved and this is 409 quiz.attempt_closed. 400 quiz.answer_invalid / quiz.question_invalid")
	public PaperSaved save(@PathVariable UUID schoolId, @PathVariable UUID quizId, @PathVariable UUID attemptId, @Valid @RequestBody PaperSaveRequest r) {
		return this.attempts.save(CurrentUser.require(), schoolId, quizId, attemptId, r);
	}

	@PostMapping("/{quizId}/attempts/{attemptId}/submit")
	@Operation(operationId = "submitQuizAttempt",
			summary = "Hands the attempt in (idempotent: a handed-in attempt answers its state). After the deadline it is 409 quiz.attempt_closed and the attempt ended at its deadline. Marks are told only when the assessment is published")
	public PaperAttempt submit(@PathVariable UUID schoolId, @PathVariable UUID quizId, @PathVariable UUID attemptId) {
		return this.attempts.submit(CurrentUser.require(), schoolId, quizId, attemptId);
	}

	@GetMapping("/{quizId}/review")
	@Operation(operationId = "getQuizReview",
			summary = "The child's counted attempt with the answers, the key and the explanations: only after the quiz is over and released its answers, its marks are published and the child handed an attempt in; otherwise 403 quiz.review_unavailable (the same answer for every missing condition). A student reads their own; a guardian passes studentId")
	public Review review(@PathVariable UUID schoolId, @PathVariable UUID quizId, @RequestParam(required = false) UUID studentId) {
		return this.reviews.review(CurrentUser.require(), schoolId, quizId, studentId);
	}

}
