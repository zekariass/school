package com.nemaz.school.grading.api;

import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultUpdateRequest;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultView;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultsRequest;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultsSheet;
import com.nemaz.school.grading.application.MarklistModels.PeriodResultsUnpublishRequest;
import com.nemaz.school.grading.application.MarklistReports;
import com.nemaz.school.grading.application.PeriodResultService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The results of a class across its subjects in a period, and the rank (M40, D25 and D26). For the staff who read the whole class (its
 * lead and co-teachers, grading managers and readers); a subject teacher gets 403, an outsider 404. The list is in name order and never
 * in rank order; ranks appear only while the school's rank visibility lets staff see them. Families read their own published row
 * through {@code GET /grading/period-results}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/classes/{classId}")
@Tag(name = "grading-period-results")
public class PeriodResultController {

	private final PeriodResultService results;

	private final MarklistReports reports;

	PeriodResultController(PeriodResultService results, MarklistReports reports) {
		this.results = results;
		this.reports = reports;
	}

	@GetMapping("/period-results")
	@Operation(operationId = "listPeriodResults", summary = "The results of the class in a period, by student name (never by rank), with the rank rule in force; 403 grading.not_allowed for a subject teacher")
	public PeriodResultsSheet list(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam UUID academicPeriodId) {
		return this.results.list(CurrentUser.require(), schoolId, classId, academicPeriodId);
	}

	@PostMapping("/period-results/compute")
	@Operation(operationId = "computePeriodResults",
			summary = "(Re)computes the totals, averages, labels and (only when the school's rank visibility is not NONE) the competition ranks of the class from its published period grades, starting from the grades (never by deltas). Lead and co-teachers and grading managers. 409 grading.period_results_published")
	public PeriodResultsSheet compute(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PeriodResultsRequest r) {
		return this.results.compute(CurrentUser.require(), schoolId, classId, r.academicPeriodId());
	}

	@PutMapping("/period-results/{resultId}")
	@Operation(operationId = "updatePeriodResult",
			summary = "The conduct label, the homeroom comment and (last period of the academic year only) the promotion decision of one student; not after publication. 400 grading.promotion_not_year_end; 409 grading.period_results_published / grading.result_changed")
	public PeriodResultView update(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID resultId,
			@Valid @RequestBody PeriodResultUpdateRequest r) {
		return this.results.update(CurrentUser.require(), schoolId, classId, resultId, r);
	}

	@PostMapping("/period-results/publish")
	@Operation(operationId = "publishPeriodResults",
			summary = "Recomputes, then releases the results that have an average to the students and their guardians (who read only their own row; no notification is sent). 409 grading.nothing_to_publish")
	public PeriodResultsSheet publish(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PeriodResultsRequest r) {
		return this.results.publish(CurrentUser.require(), schoolId, classId, r.academicPeriodId());
	}

	@PostMapping("/period-results/unpublish")
	@Operation(operationId = "unpublishPeriodResults", summary = "Takes published results back (school.grading.manage, with a reason code). 409 grading.period_results_not_published")
	public PeriodResultsSheet unpublish(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody PeriodResultsUnpublishRequest r) {
		return this.results.unpublish(CurrentUser.require(), schoolId, classId, r);
	}

	@GetMapping("/period-results/report.csv")
	@RequiresStepUp
	@Operation(operationId = "exportPeriodResults",
			summary = "The class's period results as a CSV download (name order; rank columns only where staff may see ranks). Audited, rate limited (10 per 10 minutes, 429 grading.export_rate_limited)",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> export(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam UUID academicPeriodId) {
		return MarklistController.csv(this.reports.exportResults(CurrentUser.require(), schoolId, classId, academicPeriodId));
	}

}
