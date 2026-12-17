package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.ExamFamilyModels.FamilyExamCard;
import com.nemaz.school.grading.application.ExamFamilyViews;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * <b>A guardian's view of a child's online exams</b> (M42 follow-up). Only a guardian whose link is ACTIVE, not custody-restricted
 * and allows academics (a student reads their own exams at {@code GET /exams}); everybody else is 404 {@code grading.student_not_found}.
 * Every response is built from {@code ExamFamilyModels}: no question, solution, access code, signal or mark;
 * {@code QuizSecrecyArchitectureTest} enforces it on every type reachable from here.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/exams/family")
@Tag(name = "exams")
public class ExamFamilyController {

	private final ExamFamilyViews views;

	ExamFamilyController(ExamFamilyViews views) {
		this.views = views;
	}

	@GetMapping
	@Operation(operationId = "listChildExams",
			summary = "The online exams of a child's classes for the child's guardian, newest first: title, time, state and whether the child sat the exam, never anything of its questions. studentId is required. 404 grading.student_not_found (not a guardian of the child, a restricted or revoked link, a link without academics, a student's own id); 400 grading.student_required; 403 grading.feature_disabled / exam.feature_disabled")
	public CursorPage<FamilyExamCard> list(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.views.cards(CurrentUser.require(), schoolId, studentId, cursor, limit);
	}

}
