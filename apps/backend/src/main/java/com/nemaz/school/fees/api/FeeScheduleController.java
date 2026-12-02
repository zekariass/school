package com.nemaz.school.fees.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.fees.application.FeeModels.ManualRunRequest;
import com.nemaz.school.fees.application.FeeModels.RunExceptionView;
import com.nemaz.school.fees.application.FeeModels.RunStatus;
import com.nemaz.school.fees.application.FeeModels.RunTrigger;
import com.nemaz.school.fees.application.FeeModels.RunView;
import com.nemaz.school.fees.application.FeeModels.ScheduleRequest;
import com.nemaz.school.fees.application.FeeModels.ScheduleStatus;
import com.nemaz.school.fees.application.FeeModels.ScheduleUpdate;
import com.nemaz.school.fees.application.FeeModels.ScheduleView;
import com.nemaz.school.fees.application.FeeScheduleService;
import com.nemaz.school.fees.application.InvoiceRunService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Billing schedules (the periodic payment set-up) and invoice runs. Activating a schedule and approving a manual run need a second
 * person (a different holder of {@code school.fees.manage}) unless the school switched single-person mode on; the audit flags that.
 */
@RestController
@Tag(name = "fees")
public class FeeScheduleController {

	private static final String BASE = "/api/v1/schools/{schoolId}/fees";

	private final FeeScheduleService schedules;

	private final InvoiceRunService runs;

	FeeScheduleController(FeeScheduleService schedules, InvoiceRunService runs) {
		this.schedules = schedules;
		this.runs = runs;
	}

	@GetMapping(BASE + "/schedules")
	@Operation(operationId = "listFeeSchedules", summary = "Billing schedules, newest first (school.fees.read)")
	public CursorPage<ScheduleView> list(@PathVariable UUID schoolId, @RequestParam(required = false) UUID feeStructureId,
			@RequestParam(required = false) ScheduleStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.schedules.list(CurrentUser.require(), schoolId, feeStructureId, status, cursor, limit);
	}

	@PostMapping(BASE + "/schedules")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createFeeSchedule", summary = "Creates a DRAFT billing schedule that bills the structure's items of the same cycle (school.fees.manage). One live schedule per structure and cycle (409 fee.schedule_exists). 400 fee.schedule_invalid")
	public ScheduleView create(@PathVariable UUID schoolId, @Valid @RequestBody ScheduleRequest request) {
		return this.schedules.create(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/schedules/{scheduleId}")
	@Operation(operationId = "getFeeSchedule", summary = "One billing schedule (school.fees.read). 404 fee.schedule_not_found")
	public ScheduleView get(@PathVariable UUID schoolId, @PathVariable UUID scheduleId) {
		return this.schedules.get(CurrentUser.require(), schoolId, scheduleId);
	}

	@PatchMapping(BASE + "/schedules/{scheduleId}")
	@Operation(operationId = "updateFeeSchedule", summary = "Edits a DRAFT schedule (school.fees.manage); an activated schedule cannot change. 409 fee.schedule_not_draft")
	public ScheduleView update(@PathVariable UUID schoolId, @PathVariable UUID scheduleId, @Valid @RequestBody ScheduleUpdate request) {
		return this.schedules.update(CurrentUser.require(), schoolId, scheduleId, request);
	}

	@PostMapping(BASE + "/schedules/{scheduleId}/activate")
	@Operation(operationId = "activateFeeSchedule", summary = "Activates a DRAFT schedule (school.fees.manage) by somebody other than its creator: 403 fee.second_person_required otherwise, unless the school switched fees.single_person_mode on or fees.second_approval off (the audit row is flagged). 409 fee.structure_not_active, fee.schedule_no_items, fee.schedule_no_periods, fee.schedule_state. After this the job invoices every period by itself")
	public ScheduleView activate(@PathVariable UUID schoolId, @PathVariable UUID scheduleId) {
		return this.schedules.activate(CurrentUser.require(), schoolId, scheduleId);
	}

	@PostMapping(BASE + "/schedules/{scheduleId}/pause")
	@Operation(operationId = "pauseFeeSchedule", summary = "Pauses an ACTIVE schedule (school.fees.manage); periods that fall in the pause are not back-billed. 409 fee.schedule_state")
	public ScheduleView pause(@PathVariable UUID schoolId, @PathVariable UUID scheduleId) {
		return this.schedules.pause(CurrentUser.require(), schoolId, scheduleId);
	}

	@PostMapping(BASE + "/schedules/{scheduleId}/resume")
	@Operation(operationId = "resumeFeeSchedule", summary = "Resumes a PAUSED schedule (school.fees.manage) with the same approval it already had. 409 fee.schedule_state, fee.schedule_no_periods")
	public ScheduleView resume(@PathVariable UUID schoolId, @PathVariable UUID scheduleId) {
		return this.schedules.resume(CurrentUser.require(), schoolId, scheduleId);
	}

	@PostMapping(BASE + "/schedules/{scheduleId}/end")
	@Operation(operationId = "endFeeSchedule", summary = "Ends a schedule for good (school.fees.manage); issued invoices stay. Idempotent")
	public ScheduleView end(@PathVariable UUID schoolId, @PathVariable UUID scheduleId) {
		return this.schedules.end(CurrentUser.require(), schoolId, scheduleId);
	}

	// --- runs -----------------------------------------------------------------------------------------

	@GetMapping(BASE + "/runs")
	@Operation(operationId = "listInvoiceRuns", summary = "Invoice runs, newest first: scheduled ones, manual ones and dry runs (school.fees.read)")
	public CursorPage<RunView> listRuns(@PathVariable UUID schoolId, @RequestParam(required = false) RunTrigger trigger,
			@RequestParam(required = false) Boolean dryRun, @RequestParam(required = false) RunStatus status,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.runs.list(CurrentUser.require(), schoolId, trigger, dryRun, status, cursor, limit);
	}

	@PostMapping(BASE + "/runs")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createInvoiceRun", summary = "A manual invoice run for the period that contains periodDate (school.fees.manage). dryRun=true counts what would be billed and writes nothing; a real run needs dryRunId of such a dry run (same period, at most 24 hours old: 409 fee.run_dry_run_required) and waits for a second person's approval (awaitingApproval) unless the school allows one person to do both, in which case it runs at once. 409 fee.run_in_progress, fee.structure_not_active, fee.run_no_items, 400 fee.run_period_invalid")
	public RunView createRun(@PathVariable UUID schoolId, @Valid @RequestBody ManualRunRequest request) {
		return this.runs.manualRun(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/runs/{runId}")
	@Operation(operationId = "getInvoiceRun", summary = "One invoice run with its counts (school.fees.read). 404 fee.run_not_found")
	public RunView getRun(@PathVariable UUID schoolId, @PathVariable UUID runId) {
		return this.runs.get(CurrentUser.require(), schoolId, runId);
	}

	@GetMapping(BASE + "/runs/{runId}/exceptions")
	@Operation(operationId = "listInvoiceRunExceptions", summary = "The students a run could not bill (NO_ASSIGNMENT), listed here and never in a notification (school.fees.read)")
	public CursorPage<RunExceptionView> exceptions(@PathVariable UUID schoolId, @PathVariable UUID runId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.runs.exceptions(CurrentUser.require(), schoolId, runId, cursor, limit);
	}

	@PostMapping(BASE + "/runs/{runId}/approve")
	@Operation(operationId = "approveInvoiceRun", summary = "Approves a queued manual run (school.fees.manage) by somebody other than the requester (403 fee.second_person_required, unless the school allows one person) and runs it. 409 fee.run_state_invalid")
	public RunView approve(@PathVariable UUID schoolId, @PathVariable UUID runId) {
		return this.runs.approve(CurrentUser.require(), schoolId, runId);
	}

	@PostMapping(BASE + "/runs/{runId}/cancel")
	@Operation(operationId = "cancelInvoiceRun", summary = "Cancels a manual run that still waits for its approval (school.fees.manage). 409 fee.run_state_invalid")
	public RunView cancel(@PathVariable UUID schoolId, @PathVariable UUID runId) {
		return this.runs.cancel(CurrentUser.require(), schoolId, runId);
	}

}
