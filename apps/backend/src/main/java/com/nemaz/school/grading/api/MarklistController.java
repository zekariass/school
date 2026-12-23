package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.grading.application.AmendmentService;
import com.nemaz.school.grading.application.GradingModels.UnpublishRequest;
import com.nemaz.school.grading.application.MarklistModels.AmendmentRequest;
import com.nemaz.school.grading.application.MarklistModels.AmendmentView;
import com.nemaz.school.grading.application.MarklistModels.MarklistOpenRequest;
import com.nemaz.school.grading.application.MarklistModels.MarklistReopenRequest;
import com.nemaz.school.grading.application.MarklistModels.MarklistSheet;
import com.nemaz.school.grading.application.MarklistModels.MarklistView;
import com.nemaz.school.grading.application.MarklistModels.SubjectStatistics;
import com.nemaz.school.grading.application.MarklistReports;
import com.nemaz.school.grading.application.MarklistReports.ExportFile;
import com.nemaz.school.grading.application.MarklistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The marklists of a class (M40): the workflow that finalizes and publishes one subject's marks, its reports and the amendments of a
 * published marklist. Staff only; a subject teacher sees only the marklists of their subjects (404 for the rest). Approval and the
 * decision on an amendment need {@code school.grading.approve} and never the person who submitted or requested.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/classes/{classId}")
@Tag(name = "grading-marklists")
public class MarklistController {

	static final MediaType CSV = new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8);

	private final MarklistService marklists;

	private final AmendmentService amendments;

	private final MarklistReports reports;

	MarklistController(MarklistService marklists, AmendmentService amendments, MarklistReports reports) {
		this.marklists = marklists;
		this.amendments = amendments;
		this.reports = reports;
	}

	@GetMapping("/marklists")
	@Operation(operationId = "listMarklists", summary = "The marklists of a class with what the caller may do next (a subject teacher sees only their subjects)")
	public List<MarklistView> list(@PathVariable UUID schoolId, @PathVariable UUID classId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID academicPeriodId) {
		return this.marklists.list(CurrentUser.require(), schoolId, classId, subjectId, academicPeriodId);
	}

	@PostMapping("/marklists")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "openMarklist", summary = "Opens the marklist of a subject and period (its plan must be ACTIVE or LOCKED). 409 grading.plan_not_active / grading.marklist_exists")
	public MarklistView open(@PathVariable UUID schoolId, @PathVariable UUID classId, @Valid @RequestBody MarklistOpenRequest r) {
		return this.marklists.open(CurrentUser.require(), schoolId, classId, r);
	}

	@GetMapping("/marklists/{marklistId}")
	@Operation(operationId = "getMarklist", summary = "A marklist with its plan, the ACTIVE students of the class and each one's components, score and label. 404 grading.marklist_not_found")
	public MarklistSheet get(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return this.marklists.get(CurrentUser.require(), schoolId, classId, marklistId);
	}

	@GetMapping("/marklists/{marklistId}/statistics")
	@Operation(operationId = "getMarklistStatistics", summary = "Mean, median, range, pass rate and distribution of the subject's period scores: numbers only, no name and no student id")
	public SubjectStatistics statistics(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return this.reports.statistics(CurrentUser.require(), schoolId, classId, marklistId);
	}

	@GetMapping("/marklists/{marklistId}/report.csv")
	@RequiresStepUp
	@Operation(operationId = "exportMarklist",
			summary = "The marklist as a CSV download: UTF-8 with a byte order mark, CRLF line ends, headers in the caller's language, spreadsheet formulas neutralized, in name order. Audited, rate limited (10 per 10 minutes, 429 grading.export_rate_limited)",
			responses = @ApiResponse(responseCode = "200", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
	public ResponseEntity<byte[]> exportMarklist(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return csv(this.reports.exportMarklist(CurrentUser.require(), schoolId, classId, marklistId));
	}

	@PostMapping("/marklists/{marklistId}/submit")
	@Operation(operationId = "submitMarklist",
			summary = "Submits the marklist: recomputes the period grades from the marks and locks the entry (marks and lines become FINAL). 409 grading.marklist_status / component_empty / marklist_incomplete / period_results_published")
	public MarklistView submit(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return this.marklists.submit(CurrentUser.require(), schoolId, classId, marklistId);
	}

	@PostMapping("/marklists/{marklistId}/approve")
	@Operation(operationId = "approveMarklist",
			summary = "Approves a submitted marklist (school.grading.approve, only where the school requires approval, never the person who submitted it). 409 grading.approver_same_person / approval_not_required / marklist_status")
	public MarklistView approve(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return this.marklists.approve(CurrentUser.require(), schoolId, classId, marklistId);
	}

	@PostMapping("/marklists/{marklistId}/reopen")
	@Operation(operationId = "reopenMarklist", summary = "Sends a submitted or approved marklist back for correction, with a reason code. 409 grading.marklist_status / period_results_published")
	public MarklistView reopen(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId,
			@Valid @RequestBody MarklistReopenRequest r) {
		return this.marklists.reopen(CurrentUser.require(), schoolId, classId, marklistId, r);
	}

	@PostMapping("/marklists/{marklistId}/publish")
	@Operation(operationId = "publishMarklist",
			summary = "Publishes the marklist: the assessments of the plan and the period lines become visible to the students and their guardians together, who are told generically. 409 grading.approval_required / marklist_status / period_results_published")
	public MarklistView publish(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return this.marklists.publish(CurrentUser.require(), schoolId, classId, marklistId);
	}

	@PostMapping("/marklists/{marklistId}/unpublish")
	@Operation(operationId = "unpublishMarklist", summary = "Takes a published marklist back (school.grading.manage, with a reason code). 409 grading.marklist_not_published / period_results_published")
	public MarklistView unpublish(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId,
			@Valid @RequestBody UnpublishRequest r) {
		return this.marklists.unpublish(CurrentUser.require(), schoolId, classId, marklistId, r);
	}

	// --- amendments --------------------------------------------------------------------------------------

	@GetMapping("/marklists/{marklistId}/amendments")
	@Operation(operationId = "listMarklistAmendments", summary = "The proposed and decided changes of a published marklist (staff who may read the subject)")
	public List<AmendmentView> listAmendments(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId) {
		return this.amendments.list(CurrentUser.require(), schoolId, classId, marklistId);
	}

	@PostMapping("/marklists/{marklistId}/amendments")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "requestMarklistAmendment",
			summary = "Proposes a change of a published result with a reason code; somebody else decides. 409 grading.marklist_not_published / amendment_pending / amendment_rubric_unsupported; 400 grading.amendment_no_change / score_out_of_range; 404 grading.result_not_found")
	public AmendmentView requestAmendment(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId,
			@Valid @RequestBody AmendmentRequest r) {
		return this.amendments.request(CurrentUser.require(), schoolId, classId, marklistId, r);
	}

	@PostMapping("/marklists/{marklistId}/amendments/{amendmentId}/approve")
	@Operation(operationId = "approveMarklistAmendment",
			summary = "Approves a proposal (school.grading.approve, never the requester): the change is made, recorded in the append-only ledger, the period grades and results recomputed, and the family told that a result in the subject changed. 409 grading.approver_same_person / amendment_decided")
	public AmendmentView approveAmendment(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId, @PathVariable UUID amendmentId) {
		return this.amendments.approve(CurrentUser.require(), schoolId, classId, marklistId, amendmentId);
	}

	@PostMapping("/marklists/{marklistId}/amendments/{amendmentId}/reject")
	@Operation(operationId = "rejectMarklistAmendment", summary = "Rejects a proposal (school.grading.approve, never the requester); nothing changes")
	public AmendmentView rejectAmendment(@PathVariable UUID schoolId, @PathVariable UUID classId, @PathVariable UUID marklistId, @PathVariable UUID amendmentId) {
		return this.amendments.reject(CurrentUser.require(), schoolId, classId, marklistId, amendmentId);
	}

	static ResponseEntity<byte[]> csv(ExportFile file) {
		return ResponseEntity.ok()
			.contentType(CSV)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.body(file.content());
	}

}
