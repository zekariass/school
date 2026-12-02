package com.nemaz.school.academic.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.academic.application.RolloverModels.ClassOverride;
import com.nemaz.school.academic.application.RolloverModels.RolloverJobView;
import com.nemaz.school.academic.application.RolloverModels.RolloverOptions;
import com.nemaz.school.academic.application.RolloverModels.RolloverPreview;
import com.nemaz.school.academic.application.RolloverService;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The year-end rollover of a school (U-13): preview, then commit. Only {@code school.academic.manage} (school-wide, so campus
 * administrators and teachers cannot); a caller who cannot see the school gets 404, a member without the permission 403.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/rollovers")
@Tag(name = "year-end-rollover")
public class RolloverController {

	private final RolloverService service;

	RolloverController(RolloverService service) {
		this.service = service;
	}

	@PostMapping("/preview")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "previewRollover",
			summary = "Dry run of the move from one academic year to the next: which classes of the new year are created or reused, where every student goes, who graduates, repeats or is skipped, and what needs attention. Stores a job (replacing an older uncommitted preview of the same two years); nothing else changes")
	public RolloverPreview preview(@PathVariable UUID schoolId, @Valid @RequestBody PreviewRequest r) {
		return this.service.preview(CurrentUser.require(), schoolId, r.fromYearId(), r.toYearId(),
				new RolloverOptions(r.heldBackStudentIds(), Boolean.TRUE.equals(r.copyLeadTeacher()), r.classOverrides()));
	}

	@PostMapping("/{jobId}/commit")
	@Operation(operationId = "commitRollover",
			summary = "Carry out a previewed rollover (409 rollover.plan_changed when the school's data no longer gives the preview's plan). Repeating the call is safe: a finished job answers with its result, an interrupted one resumes; no class or membership is duplicated")
	public RolloverJobView commit(@PathVariable UUID schoolId, @PathVariable UUID jobId) {
		return this.service.commit(CurrentUser.require(), schoolId, jobId);
	}

	@GetMapping("/{jobId}")
	@Operation(operationId = "getRollover", summary = "One rollover job: its status, the planned totals and what it has done so far")
	public RolloverJobView job(@PathVariable UUID schoolId, @PathVariable UUID jobId) {
		return this.service.job(CurrentUser.require(), schoolId, jobId);
	}

	@GetMapping
	@Operation(operationId = "listRollovers", summary = "The school's latest rollover jobs, newest first (a short list, no paging)")
	public List<RolloverJobView> jobs(@PathVariable UUID schoolId) {
		return this.service.jobs(CurrentUser.require(), schoolId);
	}

	public record PreviewRequest(@NotNull(message = "validation.required") UUID fromYearId,
			@NotNull(message = "validation.required") UUID toYearId,
			@Size(max = 5000, message = "validation.tooLong") @Schema(description = "Students (user ids) who repeat their grade instead of moving up") List<@NotNull UUID> heldBackStudentIds,
			@Schema(description = "Give the next year's class the old class's ACTIVE lead teacher (default false: teachers are not carried over)") Boolean copyLeadTeacher,
			@Size(max = 500, message = "validation.tooLong") @Valid List<@NotNull @Valid ClassOverride> classOverrides) {
	}

}
