package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.FamilyViews;
import com.nemaz.school.grading.application.GradingModels.Capabilities;
import com.nemaz.school.grading.application.GradingModels.FamilyPeriodGrade;
import com.nemaz.school.grading.application.GradingModels.FamilyResult;
import com.nemaz.school.grading.application.MarklistModels.FamilyPeriodResult;
import com.nemaz.school.grading.application.PeriodResultService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What students and their guardians read (M18a): the child's own PUBLISHED results and period grades. The student reads their own
 * (studentId absent); a guardian names the child (an ACTIVE link that is not custody-restricted and allows academics). Anything
 * else is 404 {@code grading.student_not_found}, as for an unknown id. Never an unpublished mark, a classmate, an average or a rank.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/grading")
@Tag(name = "grading")
public class FamilyGradesController {

	private final FamilyViews views;

	private final PeriodResultService periodResults;

	FamilyGradesController(FamilyViews views, PeriodResultService periodResults) {
		this.views = views;
		this.periodResults = periodResults;
	}

	@GetMapping("/capabilities")
	@Operation(operationId = "getGradingCapabilities",
			summary = "Whether the school has grading switched on and what the caller may do with it, for menus. 404 unless the caller belongs to the school or guards one of its students; a school without grading answers enabled=false")
	public Capabilities capabilities(@PathVariable UUID schoolId) {
		return this.views.capabilities(CurrentUser.require(), schoolId);
	}

	@GetMapping("/results")
	@Operation(operationId = "listPublishedResults",
			summary = "The child's published results, newest first. A student reads their own; a guardian passes studentId. 404 grading.student_not_found; 400 grading.student_required")
	public CursorPage<FamilyResult> results(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) UUID subjectId, @RequestParam(required = false) UUID academicPeriodId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.views.results(CurrentUser.require(), schoolId, studentId, subjectId, academicPeriodId, cursor, limit);
	}

	@GetMapping("/period-grades")
	@Operation(operationId = "listPublishedPeriodGrades",
			summary = "The child's published period grades (at most 300, newest period first). A student reads their own; a guardian passes studentId. 404 grading.student_not_found")
	public List<FamilyPeriodGrade> periodGrades(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) UUID academicPeriodId) {
		return this.views.periodGrades(CurrentUser.require(), schoolId, studentId, academicPeriodId);
	}

	@GetMapping("/period-results")
	@Operation(operationId = "listPublishedPeriodResults",
			summary = "The child's published period results (total, average, label, conduct, comment, promotion at year end). The rank and the size of the ranked group are present only when the school's rank visibility is OWN and the child is ranked: only the child's own, never a list or another child (D26). A student reads their own; a guardian passes studentId. 404 grading.student_not_found")
	public List<FamilyPeriodResult> periodResults(@PathVariable UUID schoolId, @RequestParam(required = false) UUID studentId,
			@RequestParam(required = false) UUID academicPeriodId) {
		return this.periodResults.familyResults(CurrentUser.require(), schoolId, studentId, academicPeriodId);
	}

}
