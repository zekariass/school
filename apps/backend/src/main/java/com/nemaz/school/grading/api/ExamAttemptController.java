package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.ExamAttemptService;
import com.nemaz.school.grading.application.ExamPaperModels.ExamCard;
import com.nemaz.school.grading.application.ExamPaperModels.ExamPage;
import com.nemaz.school.grading.application.ExamPaperModels.ExamPageRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSaveRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSaved;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSession;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSignalsRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamStartRequest;
import com.nemaz.school.grading.application.ExamPaperModels.ExamSubmitRequest;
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
 * <b>The student's side of online exams</b> (M42). Only the student themself: everybody else, guardians included, is 404.
 * <b>Answer secrecy:</b> every response is built from {@code ExamPaperModels} and {@code QuizPaperModels}, which carry no solution,
 * no explanation, no verdict and no points; {@code QuizSecrecyArchitectureTest} enforces it on every type reachable from here.
 * Marks and answers are told only by the quiz engine's released review. The device key and the access code travel in request
 * bodies, never in a URL.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/exams")
@Tag(name = "exams")
public class ExamAttemptController {

	private final ExamAttemptService attempts;

	ExamAttemptController(ExamAttemptService attempts) {
		this.attempts = attempts;
	}

	@GetMapping
	@Operation(operationId = "listMyExams", summary = "The online exams of the caller's classes (students only), without anything of their questions. 404 exam.sitting_not_found; 403 exam.feature_disabled")
	public CursorPage<ExamCard> list(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.attempts.cards(CurrentUser.require(), schoolId, cursor, limit);
	}

	@PostMapping("/{sittingId}/start")
	@Operation(operationId = "startExam",
			summary = "Starts the caller's attempt or resumes it (no Idempotency-Key). The server computes the deadline. 409 exam.not_open_yet / exam.closed / exam.attempt_closed / exam.attempt_changed; 403 exam.access_code_invalid / exam.network_not_allowed; 429 exam.access_code_rate_limited")
	public ExamSession start(@PathVariable UUID schoolId, @PathVariable UUID sittingId, @Valid @RequestBody ExamStartRequest r) {
		return this.attempts.start(CurrentUser.require(), schoolId, sittingId, r);
	}

	@PostMapping("/{sittingId}/paper")
	@Operation(operationId = "getExamPage",
			summary = "One question set of the caller's paper. 404 exam.attempt_not_found; 409 exam.device_changed / exam.attempt_closed; 400 exam.page_invalid; 403 exam.network_not_allowed")
	public ExamPage page(@PathVariable UUID schoolId, @PathVariable UUID sittingId, @Valid @RequestBody ExamPageRequest r) {
		return this.attempts.page(CurrentUser.require(), schoolId, sittingId, r);
	}

	@PutMapping("/{sittingId}/answers")
	@Operation(operationId = "saveExamAnswers",
			summary = "Saves answers (autosave; a passed sequence changes nothing). After the deadline the attempt ends with what was saved and this is 409 exam.attempt_closed. 409 exam.device_changed / exam.attempt_changed; 403 exam.network_not_allowed")
	public ExamSaved save(@PathVariable UUID schoolId, @PathVariable UUID sittingId, @Valid @RequestBody ExamSaveRequest r) {
		return this.attempts.save(CurrentUser.require(), schoolId, sittingId, r);
	}

	@PostMapping("/{sittingId}/submit")
	@Operation(operationId = "submitExam", summary = "Hands the attempt in (idempotent). After the deadline it is 409 exam.attempt_closed. 409 exam.device_changed / exam.attempt_changed")
	public ExamSession submit(@PathVariable UUID schoolId, @PathVariable UUID sittingId, @Valid @RequestBody ExamSubmitRequest r) {
		return this.attempts.submit(CurrentUser.require(), schoolId, sittingId, r);
	}

	@PostMapping("/{sittingId}/signals")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "reportExamSignals", summary = "What the exam screen noticed (focus, connection). Shown to the teacher; changes nothing. 409 exam.device_changed / exam.attempt_changed")
	public void signals(@PathVariable UUID schoolId, @PathVariable UUID sittingId, @Valid @RequestBody ExamSignalsRequest r) {
		this.attempts.signals(CurrentUser.require(), schoolId, sittingId, r);
	}

}
