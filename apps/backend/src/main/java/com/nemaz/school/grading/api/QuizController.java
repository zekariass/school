package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.GradingModels.ObjectivesRequest;
import com.nemaz.school.grading.application.QuizAttemptGrading;
import com.nemaz.school.grading.application.QuizAuthoringService;
import com.nemaz.school.grading.application.QuizModels.QuizAttemptDetail;
import com.nemaz.school.grading.application.QuizModels.QuizAttemptSummary;
import com.nemaz.school.grading.application.QuizModels.QuizDetail;
import com.nemaz.school.grading.application.QuizModels.QuizGradeRequest;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionsRequest;
import com.nemaz.school.grading.application.QuizModels.QuizRequest;
import com.nemaz.school.grading.application.QuizModels.QuizSummary;
import com.nemaz.school.grading.application.QuizModels.QuizTransferResult;
import com.nemaz.school.grading.application.QuizModels.QuizUpdateRequest;
import com.nemaz.school.grading.application.QuizTags;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * <b>Staff side</b> of the quiz engine (M18b): the people who grade a class write its quizzes, give them to the students, close them,
 * grade the attempts and carry the scores into the gradebook. The rules are the gradebook's (lead and co-teachers every subject, a
 * subject teacher their subject, {@code school.grading.manage|read} for any class; 404 for what a caller may not read, 403
 * {@code grading.subject_not_allowed} for a subject they may read but not write). <b>Every response here carries answer keys: nothing
 * of this controller is for students or guardians</b> (that is {@link QuizAttemptController}).
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/classes/{classId}/quizzes")
@Tag(name = "quizzes")
public class QuizController {

	private final QuizAuthoringService quizzes;

	private final QuizAttemptGrading attempts;

	private final QuizTags tags;

	QuizController(QuizAuthoringService quizzes, QuizAttemptGrading attempts, QuizTags tags) {
		this.quizzes = quizzes;
		this.attempts = attempts;
		this.tags = tags;
	}

	@GetMapping
	@Operation(operationId = "listQuizzes", summary = "The quizzes of a class, newest first (a subject teacher sees only their subjects)")
	public CursorPage<QuizSummary> list(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.quizzes.list(CurrentUser.require(), schoolId, classId, cursor, limit);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createQuiz", summary = "A new quiz (a DRAFT) of a class with its QUIZ assessment. 400 grading.subject_invalid / period_invalid / quiz.window_invalid; 403 grading.subject_not_allowed; 409 grading.class_archived")
	public QuizDetail create(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody QuizRequest r) {
		return this.quizzes.create(CurrentUser.require(), schoolId, classId, r);
	}

	@GetMapping("/{quizId}")
	@Operation(operationId = "getQuiz", summary = "A quiz with its questions and answer keys (staff only). 404 quiz.not_found")
	public QuizDetail get(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.quizzes.get(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PatchMapping("/{quizId}")
	@Operation(operationId = "updateQuiz", summary = "Changes the settings of a quiz that is still a DRAFT; absent fields stay. 409 quiz.not_draft")
	public QuizDetail update(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @Valid @RequestBody QuizUpdateRequest r) {
		return this.quizzes.update(CurrentUser.require(), schoolId, classId, quizId, r);
	}

	@DeleteMapping("/{quizId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteQuiz", summary = "Deletes a quiz that is still a DRAFT, with its assessment. 409 quiz.not_draft")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		this.quizzes.delete(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PutMapping("/{quizId}/questions")
	@Operation(operationId = "putQuizQuestions", summary = "Makes the quiz's questions exactly the given ones, in order (a DRAFT only; an id keeps a question and its objectives). 400 quiz.question_invalid / quiz.key_invalid; 409 quiz.not_draft")
	public QuizDetail putQuestions(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @Valid @RequestBody QuizQuestionsRequest r) {
		return this.quizzes.putQuestions(CurrentUser.require(), schoolId, classId, quizId, r);
	}

	@PostMapping("/{quizId}/open")
	@Operation(operationId = "openQuiz", summary = "Gives the quiz to the students: the questions are frozen and the gradebook column opens (OPEN, its maximum the total of the points). 409 quiz.not_draft / quiz.no_questions / quiz.window_over")
	public QuizDetail open(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.quizzes.open(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PostMapping("/{quizId}/close")
	@Operation(operationId = "closeQuiz", summary = "Closes the quiz now: attempts still running end at this moment with what was saved. Idempotent. 409 quiz.not_open")
	public QuizDetail close(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.quizzes.close(CurrentUser.require(), schoolId, classId, quizId);
	}

	@PostMapping("/{quizId}/release-answers")
	@Operation(operationId = "releaseQuizAnswers", summary = "Lets students and guardians read the answers once the quiz is over and its marks are published (answersRelease MANUAL). 409 quiz.not_closed / quiz.answers_never_released")
	public QuizDetail releaseAnswers(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.quizzes.releaseAnswers(CurrentUser.require(), schoolId, classId, quizId);
	}

	@GetMapping("/{quizId}/attempts")
	@Operation(operationId = "listQuizAttempts", summary = "The attempts of a quiz (at most 2,000), by student, with the number of answers waiting for a teacher")
	public List<QuizAttemptSummary> listAttempts(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.attempts.list(CurrentUser.require(), schoolId, classId, quizId);
	}

	@GetMapping("/{quizId}/attempts/{attemptId}")
	@Operation(operationId = "getQuizAttempt", summary = "One attempt with every answer, the key and the points (staff only). 404 quiz.attempt_not_found")
	public QuizAttemptDetail getAttempt(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID attemptId) {
		return this.attempts.get(CurrentUser.require(), schoolId, classId, quizId, attemptId);
	}

	@PutMapping("/{quizId}/attempts/{attemptId}/grades")
	@Operation(operationId = "gradeQuizAttempt", summary = "Gives points (and feedback) to answers of a handed-in attempt, an essay always and any other answer to correct the machine. 409 quiz.attempt_in_progress / quiz.attempt_changed / grading.assessment_published; 400 quiz.points_out_of_range")
	public QuizAttemptDetail grade(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID attemptId,
			@Valid @RequestBody QuizGradeRequest r) {
		return this.attempts.grade(CurrentUser.require(), schoolId, classId, quizId, attemptId, r);
	}

	@PostMapping("/{quizId}/results/transfer")
	@Operation(operationId = "transferQuizResults", summary = "Copies each student's counted score into the quiz's gradebook column through the gradebook's own write (it is published separately, as any assessment). 409 quiz.not_closed / quiz.grading_incomplete / grading.assessment_published")
	public QuizTransferResult transfer(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId) {
		return this.attempts.transfer(CurrentUser.require(), schoolId, classId, quizId);
	}

	@GetMapping("/{quizId}/questions/{questionId}/objectives")
	@Operation(operationId = "getQuizQuestionObjectives", summary = "The learning objectives a question is tagged with (empty while the school's curriculum feature is off)")
	public List<ObjectiveTag> getObjectives(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID questionId) {
		return this.tags.get(CurrentUser.require(), schoolId, classId, quizId, questionId);
	}

	@PutMapping("/{quizId}/questions/{questionId}/objectives")
	@Operation(operationId = "putQuizQuestionObjectives", summary = "Makes the question's learning objectives exactly the given ones. 409 grading.assessment_published; 403 curriculum.feature_disabled; 422 curriculum.objective_unavailable / curriculum.too_many_tags")
	public List<ObjectiveTag> putObjectives(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID quizId, @PathVariable UUID questionId,
			@Valid @RequestBody ObjectivesRequest r) {
		return this.tags.replace(CurrentUser.require(), schoolId, classId, quizId, questionId, r.objectiveIds());
	}

}
