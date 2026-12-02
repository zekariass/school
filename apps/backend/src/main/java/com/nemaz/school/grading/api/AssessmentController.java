package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.AssessmentService;
import com.nemaz.school.grading.application.AssessmentTags;
import com.nemaz.school.grading.application.GradebookViews;
import com.nemaz.school.grading.application.GradingModels.AssessmentRequest;
import com.nemaz.school.grading.application.GradingModels.AssessmentResults;
import com.nemaz.school.grading.application.GradingModels.AssessmentStatus;
import com.nemaz.school.grading.application.GradingModels.AssessmentUpdateRequest;
import com.nemaz.school.grading.application.GradingModels.AssessmentView;
import com.nemaz.school.grading.application.GradingModels.Gradebook;
import com.nemaz.school.grading.application.GradingModels.ObjectivesRequest;
import com.nemaz.school.grading.application.GradingModels.OverrideRequest;
import com.nemaz.school.grading.application.GradingModels.PeriodCommentRequest;
import com.nemaz.school.grading.application.GradingModels.PeriodComputed;
import com.nemaz.school.grading.application.GradingModels.PeriodGradeView;
import com.nemaz.school.grading.application.GradingModels.PeriodRequest;
import com.nemaz.school.grading.application.GradingModels.PeriodUnpublishRequest;
import com.nemaz.school.grading.application.GradingModels.ResultsRequest;
import com.nemaz.school.grading.application.GradingModels.ResultsWritten;
import com.nemaz.school.grading.application.GradingModels.UnpublishRequest;
import com.nemaz.school.grading.application.PeriodGradeService;
import com.nemaz.school.grading.application.ResultService;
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
 * The gradebook of a class (M18a): assessments, their results, the grid and the period grades. For the people who grade the class:
 * its lead and co-teachers (every subject), its subject teachers (their subject), {@code school.grading.manage} (write, any class)
 * and {@code school.grading.read} (read, any class). A caller who cannot see the school or class gets 404, one who can see the
 * class but not grade it 403 {@code grading.not_allowed}, a subject they may not write 403 {@code grading.subject_not_allowed}, an
 * assessment they may not read 404, a school without grading 403 {@code grading.feature_disabled}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/classes/{classId}")
@Tag(name = "grading")
public class AssessmentController {

	private final AssessmentService assessments;

	private final ResultService results;

	private final GradebookViews views;

	private final PeriodGradeService periods;

	private final AssessmentTags tags;

	AssessmentController(AssessmentService assessments, ResultService results, GradebookViews views, PeriodGradeService periods,
			AssessmentTags tags) {
		this.assessments = assessments;
		this.results = results;
		this.views = views;
		this.periods = periods;
		this.tags = tags;
	}

	// --- assessments -----------------------------------------------------------------------------------

	@GetMapping("/assessments")
	@Operation(operationId = "listAssessments",
			summary = "The assessments of a class, newest first, with how many marks are in (a subject teacher sees only their subjects)")
	public CursorPage<AssessmentView> list(@PathVariable UUID schoolId, @PathVariable UUID classId,
			@RequestParam(required = false) AssessmentStatus status, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID academicPeriodId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.assessments.list(CurrentUser.require(), schoolId, classId, status, subjectId, academicPeriodId, cursor, limit);
	}

	@PostMapping("/assessments")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createAssessment",
			summary = "A new assessment (EXAM, PROJECT, PARTICIPATION or CUSTOM) in a class. 400 grading.type_not_supported / subject_invalid / period_invalid / scheme_invalid / rubric_invalid / rubric_max_mismatch / max_score_required; 403 grading.subject_not_allowed; 409 grading.class_archived")
	public AssessmentView create(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody AssessmentRequest r) {
		return this.assessments.create(CurrentUser.require(), schoolId, classId, r);
	}

	@GetMapping("/assessments/{assessmentId}")
	@Operation(operationId = "getAssessment", summary = "One assessment of the class. 404 grading.assessment_not_found")
	public AssessmentView get(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId) {
		return this.assessments.get(CurrentUser.require(), schoolId, classId, assessmentId);
	}

	@PatchMapping("/assessments/{assessmentId}")
	@Operation(operationId = "updateAssessment",
			summary = "Changes an assessment that is not published; absent fields stay. 409 grading.assessment_published; grading.assessment_has_results for the maximum, scheme and rubric once a result row exists")
	public AssessmentView update(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId,
			@Valid @RequestBody AssessmentUpdateRequest r) {
		return this.assessments.update(CurrentUser.require(), schoolId, classId, assessmentId, r);
	}

	@DeleteMapping("/assessments/{assessmentId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteAssessment",
			summary = "Deletes an assessment that is not published and has no marks. 409 grading.assessment_published / grading.assessment_has_results")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId) {
		this.assessments.delete(CurrentUser.require(), schoolId, classId, assessmentId);
	}

	@GetMapping("/assessments/{assessmentId}/objectives")
	@Operation(operationId = "getAssessmentObjectives",
			summary = "The learning objectives the assessment is tagged with (empty while the school's curriculum feature is off). Whoever may read the assessment")
	public java.util.List<ObjectiveTag> getObjectives(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId) {
		return this.tags.get(CurrentUser.require(), schoolId, classId, assessmentId);
	}

	@PutMapping("/assessments/{assessmentId}/objectives")
	@Operation(operationId = "putAssessmentObjectives",
			summary = "Makes the assessment's learning objectives exactly the given ones. When its results are published each mark becomes learning evidence (not mastery) for every objective. 409 grading.assessment_published; 403 curriculum.feature_disabled; 422 curriculum.objective_unavailable / curriculum.too_many_tags")
	public java.util.List<ObjectiveTag> putObjectives(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId,
			@Valid @RequestBody ObjectivesRequest r) {
		return this.tags.replace(CurrentUser.require(), schoolId, classId, assessmentId, r.objectiveIds());
	}

	// --- results ---------------------------------------------------------------------------------------

	@GetMapping("/assessments/{assessmentId}/results")
	@Operation(operationId = "getAssessmentResults",
			summary = "An assessment with the class's ACTIVE students and every result entered, published or not (only the people who grade the class). Each result carries the version to send back as expectedVersion")
	public AssessmentResults getResults(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId) {
		return this.views.assessmentResults(CurrentUser.require(), schoolId, classId, assessmentId);
	}

	@PutMapping("/assessments/{assessmentId}/results")
	@Operation(operationId = "putAssessmentResults",
			summary = "Enters up to 200 results of an assessment in one call (the gradebook's bulk write). Each entry is answered on its own: SAVED, UNCHANGED, CONFLICT (the stored result is newer than expectedVersion: nothing is overwritten and the current result comes back) or REJECTED with a code. Always 200 when the request is well formed. 409 grading.assessment_published / grading.assessment_not_gradable; 400 grading.duplicate_entry")
	public ResultsWritten putResults(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId,
			@Valid @RequestBody ResultsRequest r) {
		return this.results.write(CurrentUser.require(), schoolId, classId, assessmentId, r);
	}

	@PostMapping("/assessments/{assessmentId}/publish")
	@Operation(operationId = "publishAssessmentResults",
			summary = "Releases the marks of the assessment to the students and their guardians (ACTIVE, unrestricted links with academics) and tells them generically. 409 grading.nothing_to_publish / grading.assessment_published. A published assessment cannot change")
	public AssessmentView publish(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId) {
		return this.results.publish(CurrentUser.require(), schoolId, classId, assessmentId);
	}

	@PostMapping("/assessments/{assessmentId}/unpublish")
	@Operation(operationId = "unpublishAssessmentResults",
			summary = "Takes published results back (school.grading.manage, with a reason code): families stop seeing them, and the published period grades built on them go back to drafts. 409 grading.assessment_not_published")
	public AssessmentView unpublish(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID assessmentId,
			@Valid @RequestBody UnpublishRequest r) {
		return this.results.unpublish(CurrentUser.require(), schoolId, classId, assessmentId, r);
	}

	// --- the grid ----------------------------------------------------------------------------------------

	@GetMapping("/gradebook")
	@Operation(operationId = "getGradebook",
			summary = "The grid of a class: ACTIVE students, the newest 60 assessments (of one subject and period when asked; a subject teacher sees only their subjects), every result, and the period grades when both a subject and a period are given")
	public Gradebook gradebook(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID academicPeriodId) {
		return this.views.gradebook(CurrentUser.require(), schoolId, classId, subjectId, academicPeriodId);
	}

	// --- period grades ---------------------------------------------------------------------------------------

	@GetMapping("/period-grades")
	@Operation(operationId = "listPeriodGrades", summary = "The period grades of a subject and academic period of a class (drafts and published)")
	public java.util.List<PeriodGradeView> listPeriodGrades(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam UUID subjectId,
			@RequestParam UUID academicPeriodId) {
		return this.periods.list(CurrentUser.require(), schoolId, classId, subjectId, academicPeriodId);
	}

	@PostMapping("/period-grades/compute")
	@Operation(operationId = "computePeriodGrades",
			summary = "(Re)computes the period grades of every ACTIVE student of the class for a subject and period from the weights of its assessments, starting from the marks (never by deltas); overrides stay. 409 grading.period_grades_published")
	public PeriodComputed compute(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PeriodRequest r) {
		return this.periods.compute(CurrentUser.require(), schoolId, classId, r);
	}

	@PutMapping("/period-grades/{periodGradeId}/override")
	@Operation(operationId = "overridePeriodGrade",
			summary = "The teacher's own score (0 to 100) for a period line, with a reason code; audited. 409 grading.period_grades_published / grading.result_changed")
	public PeriodGradeView override(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID periodGradeId,
			@Valid @RequestBody OverrideRequest r) {
		return this.periods.override(CurrentUser.require(), schoolId, classId, periodGradeId, r);
	}

	@DeleteMapping("/period-grades/{periodGradeId}/override")
	@Operation(operationId = "clearPeriodGradeOverride", summary = "Takes the teacher's override back: the computed score counts again")
	public PeriodGradeView clearOverride(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID periodGradeId) {
		return this.periods.clearOverride(CurrentUser.require(), schoolId, classId, periodGradeId);
	}

	@PutMapping("/period-grades/{periodGradeId}/comment")
	@Operation(operationId = "commentPeriodGrade", summary = "The teacher's comment on a period line (empty clears it)")
	public PeriodGradeView comment(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID periodGradeId,
			@Valid @RequestBody PeriodCommentRequest r) {
		return this.periods.comment(CurrentUser.require(), schoolId, classId, periodGradeId, r);
	}

	@PostMapping("/period-grades/publish")
	@Operation(operationId = "publishPeriodGrades",
			summary = "Recomputes, then releases the period lines that have a score to the students and their guardians. 409 grading.period_has_unpublished (an assessment of the period with a weight is not published yet) / grading.nothing_to_publish / grading.period_grades_published")
	public PeriodComputed publishPeriod(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PeriodRequest r) {
		return this.periods.publish(CurrentUser.require(), schoolId, classId, r);
	}

	@PostMapping("/period-grades/unpublish")
	@Operation(operationId = "unpublishPeriodGrades",
			summary = "Takes published period lines back (school.grading.manage, with a reason code). 409 grading.period_not_published")
	public PeriodComputed unpublishPeriod(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PeriodUnpublishRequest r) {
		return this.periods.unpublish(CurrentUser.require(), schoolId, classId, r);
	}

}
