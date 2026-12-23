package com.nemaz.school.reports.api;

import java.util.List;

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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform reports that run in the background (U-34), for the platform staff who hold each report's permission (the report checks
 * it at platform scope, exactly as its synchronous endpoint). A person without any such permission sees an empty list of types and
 * is refused (403) when asking for a report. Watching, cancelling and removing a job is {@link ReportJobController}.
 */
@RestController
@Tag(name = "platform-report-jobs")
public class PlatformReportJobController {

	private static final String BASE = "/api/v1/platform/report-jobs";

	private final ReportJobService jobs;

	PlatformReportJobController(ReportJobService jobs) {
		this.jobs = jobs;
	}

	@GetMapping(BASE + "/types")
	@Operation(operationId = "listPlatformReportJobTypes",
			summary = "The platform reports the caller may prepare in the background (empty without any platform report permission)")
	public List<ReportTypeView> types() {
		return this.jobs.platformTypes(CurrentUser.require());
	}

	@PostMapping(BASE)
	@RequiresStepUp
	@ResponseStatus(HttpStatus.ACCEPTED)
	@Idempotent
	@Operation(operationId = "startPlatformReportJob",
			summary = "Prepares a platform report in the background. 403 without the report's platform permission; 400 report.type_unknown and report.parameters_invalid; 409 report.already_running; 429 report.rate_limited (503 rate_limit.unavailable)")
	public ReportJobView start(@Valid @RequestBody StartReportRequest request) {
		return this.jobs.start(CurrentUser.require(), null, request);
	}

	@GetMapping(BASE)
	@Operation(operationId = "listPlatformReportJobs", summary = "The caller's own platform report jobs, newest first")
	public CursorPage<ReportJobView> list(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.jobs.listPlatform(CurrentUser.require(), cursor, limit);
	}

}
