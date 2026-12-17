package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.grading.application.BankModels.ComposeRequest;
import com.nemaz.school.grading.application.BankModels.ComposeResult;
import com.nemaz.school.grading.application.ExamComposer;
import com.nemaz.school.grading.application.ExamModels.QuizCapabilities;
import com.nemaz.school.grading.application.ExamModels.AccessCode;
import com.nemaz.school.grading.application.ExamModels.Accommodation;
import com.nemaz.school.grading.application.ExamModels.AccommodationRequest;
import com.nemaz.school.grading.application.ExamModels.GradingItem;
import com.nemaz.school.grading.application.ExamModels.LiveStatus;
import com.nemaz.school.grading.application.ExamModels.SittingDetail;
import com.nemaz.school.grading.application.ExamModels.SittingRequest;
import com.nemaz.school.grading.application.ExamModels.Timeline;
import com.nemaz.school.grading.application.ExamSittingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * <b>Staff side</b> of online exams (M42): composing a quiz from question banks, scheduling its sitting, the access code,
 * accommodations, the live status, the integrity timeline and the grading queue. The gradebook's rules apply, the paper is hidden
 * from non-managers until the sitting opens, and changes need the quiz's creator, the class's lead teacher or
 * {@code school.exams.manage}. Grading, closing, releasing and carrying scores into the gradebook are the quiz endpoints.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}")
@Tag(name = "exams")
public class ExamSittingController {

	private final ExamSittingService sittings;

	private final ExamComposer composer;

	ExamSittingController(ExamSittingService sittings, ExamComposer composer) {
		this.sittings = sittings;
		this.composer = composer;
	}

	@PostMapping("/questions/from-bank")
	@Idempotent
	@Operation(operationId = "composeQuizFromBanks",
			summary = "Copies picked and randomly drawn approved bank questions into a DRAFT quiz. 404 exam.question_not_found / exam.bank_not_found; 409 quiz.not_draft / exam.question_not_approved / exam.draw_not_enough / exam.too_many_questions / exam.bank_archived")
	public ComposeResult compose(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @Valid @RequestBody ComposeRequest r) {
		return this.composer.compose(CurrentUser.require(), schoolId, classId, quizId, r);
	}

	@GetMapping("/sitting/capabilities")
	@Operation(operationId = "getExamQuizCapabilities",
			summary = "What the caller may do with exams and question banks on this quiz; all false while exams are off. Same access as reading the quiz as a grader")
	public QuizCapabilities capabilities(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.sittings.capabilities(CurrentUser.require(), schoolId, classId, quizId);
	}

	@GetMapping("/sitting")
	@Operation(operationId = "getExamSitting", summary = "The quiz's online exam sitting. 404 exam.sitting_not_found")
	public SittingDetail get(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.sittings.get(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PostMapping("/sitting")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "scheduleExamSitting",
			summary = "Schedules a DRAFT quiz as an online exam: the questions are frozen. 400 exam.window_invalid / exam.network_invalid; 403 exam.not_allowed; 409 exam.sitting_exists / quiz.not_draft / quiz.no_questions")
	public SittingDetail schedule(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @Valid @RequestBody SittingRequest r) {
		return this.sittings.schedule(CurrentUser.require(), schoolId, classId, quizId, r);
	}

	@PutMapping("/sitting")
	@Operation(operationId = "updateExamSitting", summary = "Replaces the schedule before the exam opens. 409 exam.sitting_started / exam.accommodation_window")
	public SittingDetail update(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @Valid @RequestBody SittingRequest r) {
		return this.sittings.update(CurrentUser.require(), schoolId, classId, quizId, r);
	}

	@PostMapping("/sitting/cancel")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "cancelExamSitting", summary = "Cancels a sitting nobody started; the quiz is a draft again. 409 exam.has_attempts")
	public void cancel(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		this.sittings.cancel(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PostMapping("/sitting/access-code")
	@Operation(operationId = "createExamAccessCode", summary = "A new access code to read out in the room, returned once (never an Idempotency-Key). 409 exam.closed")
	public ResponseEntity<AccessCode> accessCode(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return ResponseEntity.status(HttpStatus.CREATED)
			.cacheControl(CacheControl.noStore())
			.header("Pragma", "no-cache")
			.body(this.sittings.newAccessCode(CurrentUser.require(), schoolId, classId, quizId));
	}

	@DeleteMapping("/sitting/access-code")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteExamAccessCode")
	public void removeAccessCode(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		this.sittings.removeAccessCode(CurrentUser.require(), schoolId, classId, quizId);
	}

	@GetMapping("/sitting/accommodations")
	@Operation(operationId = "listExamAccommodations", summary = "Extra time per student with its reason code (managers of the sitting only)")
	public List<Accommodation> accommodations(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.sittings.accommodations(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PutMapping("/sitting/accommodations/{studentId}")
	@Operation(operationId = "putExamAccommodation",
			summary = "Gives a student extra time. 404 exam.student_not_in_class; 409 exam.accommodation_window / exam.accommodation_in_use / exam.attempt_closed")
	public Accommodation accommodate(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID studentId,
			@Valid @RequestBody AccommodationRequest r) {
		return this.sittings.accommodate(CurrentUser.require(), schoolId, classId, quizId, studentId, r);
	}

	@DeleteMapping("/sitting/accommodations/{studentId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteExamAccommodation", summary = "Only before the student starts. 409 exam.accommodation_in_use")
	public void removeAccommodation(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID studentId) {
		this.sittings.removeAccommodation(CurrentUser.require(), schoolId, classId, quizId, studentId);
	}

	@GetMapping("/sitting/status")
	@Operation(operationId = "getExamLiveStatus", summary = "Where every student stands, with signal counts. Poll it while the exam runs")
	public LiveStatus status(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.sittings.status(CurrentUser.require(), schoolId, classId, quizId);
	}

	@GetMapping("/sitting/attempts/{attemptId}/signals")
	@Operation(operationId = "getExamTimeline", summary = "The signals of one attempt, oldest first: never a verdict. 404 exam.attempt_not_found")
	public Timeline timeline(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID attemptId) {
		return this.sittings.timeline(CurrentUser.require(), schoolId, classId, quizId, attemptId);
	}

	@GetMapping("/sitting/grading-queue")
	@Operation(operationId = "getExamGradingQueue", summary = "Essays waiting for points and short texts the machine did not accept")
	public List<GradingItem> gradingQueue(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.sittings.gradingQueue(CurrentUser.require(), schoolId, classId, quizId);
	}

}
