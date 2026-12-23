package com.nemaz.school.reports.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.reports.application.ReportJobModels.ReportJobView;
import com.nemaz.school.reports.application.ReportJobModels.ReportTypeView;
import com.nemaz.school.reports.application.ReportJobModels.StartReportRequest;
import com.nemaz.school.reports.application.ReportJobService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Background reports of a school and the jobs of the signed-in person (U-34). A job is its requester's alone: anybody else, an
 * administrator of the same school included, gets 404. The file is downloaded through {@code GET /media/{mediaId}/url}.
 */
@RestController
@Tag(name = "report-jobs")
public class ReportJobController {

	private static final String SCHOOL = "/api/v1/schools/{schoolId}/report-jobs";

	private final ReportJobService jobs;

	ReportJobController(ReportJobService jobs) {
		this.jobs = jobs;
	}

	@GetMapping(SCHOOL + "/types")
	@Operation(operationId = "listReportJobTypes",
			summary = "The reports of the school the caller may prepare in the background (the same rights as the synchronous exports), with the parameters each takes. 404 for somebody who cannot see the school; the list is empty for a member with no report")
	public List<ReportTypeView> types(@PathVariable UUID schoolId) {
		return this.jobs.types(CurrentUser.require(), schoolId);
	}

	@PostMapping(SCHOOL)
	@RequiresStepUp
	@ResponseStatus(HttpStatus.ACCEPTED)
	@Idempotent
	@Operation(operationId = "startReportJob",
			summary = "Prepares a report in the background. The caller needs what the synchronous export needs (404 outside the school, 403 without the permission or when the module is off). 400 report.type_unknown and report.parameters_invalid, 409 report.already_running (one active job per person and report type), 429 report.rate_limited (20 an hour, 503 rate_limit.unavailable). Answers 202 with the QUEUED job: poll it, then open its file")
	public ReportJobView start(@PathVariable UUID schoolId, @Valid @RequestBody StartReportRequest request) {
		return this.jobs.start(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(SCHOOL)
	@Operation(operationId = "listReportJobs",
			summary = "The caller's own report jobs of the school, newest first. Nobody sees another person's job. 404 outside the school")
	public CursorPage<ReportJobView> list(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.jobs.list(CurrentUser.require(), schoolId, cursor, limit);
	}

	@GetMapping("/api/v1/report-jobs/{jobId}")
	@Operation(operationId = "getReportJob",
			summary = "One of the caller's report jobs: status, rows written, progress, expiry and, while COMPLETED, the id of the file (open it with GET /media/{id}/url; 404 once the caller lost the report's permission). 404 report.job_not_found for any other job")
	public ReportJobView get(@PathVariable UUID jobId) {
		return this.jobs.get(CurrentUser.require(), jobId);
	}

	@PostMapping("/api/v1/report-jobs/{jobId}/cancel")
	@Operation(operationId = "cancelReportJob",
			summary = "Cancels a queued job at once, or tells a running one to stop (cancelRequested, then CANCELLED within seconds). 409 report.job_not_cancellable once it is over")
	public ReportJobView cancel(@PathVariable UUID jobId) {
		return this.jobs.cancel(CurrentUser.require(), jobId);
	}

	@DeleteMapping("/api/v1/report-jobs/{jobId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "removeReportJob",
			summary = "Deletes a ready file now (the job becomes EXPIRED), or removes a failed, cancelled or expired job from the list. 409 report.job_active while it is queued or running")
	public void remove(@PathVariable UUID jobId) {
		this.jobs.remove(CurrentUser.require(), jobId);
	}

}
