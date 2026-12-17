package com.nemaz.school.timetable.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.timetable.application.AvailabilityService;
import com.nemaz.school.timetable.application.EntryService;
import com.nemaz.school.timetable.application.GenerationService;
import com.nemaz.school.timetable.application.GeneratorModels.AvailabilityRequest;
import com.nemaz.school.timetable.application.GeneratorModels.AvailabilityView;
import com.nemaz.school.timetable.application.GeneratorModels.GenerateRequest;
import com.nemaz.school.timetable.application.GeneratorModels.JobView;
import com.nemaz.school.timetable.application.GeneratorModels.LockRequest;
import com.nemaz.school.timetable.application.TimetableAccess;
import com.nemaz.school.timetable.application.TimetableModels.EntryView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The timetable generator (M38): locking lessons, the periods teachers cannot teach, and generation runs. Everything needs
 * {@code school.timetable.manage} (404 for a caller who cannot see the school, 403 for a member without the permission, 403
 * {@code timetable.feature_disabled} when the school has no timetable). Starting a run also needs the school's setting
 * {@code timetable.generator.enabled} (403 {@code timetable.generator_disabled}); reading and cancelling runs do not.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/timetable")
@Tag(name = "timetable")
public class TimetableGeneratorController {

	private final TimetableAccess access;

	private final GenerationService generation;

	private final AvailabilityService availability;

	private final EntryService entries;

	TimetableGeneratorController(TimetableAccess access, GenerationService generation, AvailabilityService availability, EntryService entries) {
		this.access = access;
		this.generation = generation;
		this.availability = availability;
		this.entries = entries;
	}

	// --- locking -------------------------------------------------------------------------------------

	@PutMapping("/versions/{versionId}/entries/{entryId}/locked")
	@Operation(operationId = "lockTimetableEntry",
			summary = "Lock or unlock a lesson of a DRAFT version: the generator keeps a locked lesson where it is. 409 timetable.version_not_draft; 404 timetable.entry_not_found")
	public EntryView lock(@PathVariable UUID schoolId, @PathVariable UUID versionId, @PathVariable UUID entryId,
			@Valid @RequestBody LockRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.entries.setLocked(schoolId, versionId, entryId, r.locked());
	}

	// --- teacher availability ---------------------------------------------------------------------------

	@GetMapping("/teacher-availability")
	@Operation(operationId = "listTimetableTeacherAvailability",
			summary = "The periods teachers cannot teach (teachers without any are not listed; with teacherId the teacher is always returned). 404 timetable.teacher_not_found")
	public List<AvailabilityView> availability(@PathVariable UUID schoolId, @RequestParam(required = false) UUID teacherId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.availability.list(schoolId, teacherId);
	}

	@PutMapping("/teacher-availability/{teacherId}")
	@Operation(operationId = "setTimetableTeacherAvailability",
			summary = "Replace the periods a teacher cannot teach (weekday 1 = Monday plus a bell period number, or the whole day). The generator never places the teacher there. 400 timetable.teacher_invalid")
	public AvailabilityView setAvailability(@PathVariable UUID schoolId, @PathVariable UUID teacherId, @Valid @RequestBody AvailabilityRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.availability.replace(CurrentUser.require(), schoolId, teacherId, r);
	}

	// --- generation runs ----------------------------------------------------------------------------------

	@PostMapping("/versions/{versionId}/generate")
	@ResponseStatus(HttpStatus.ACCEPTED)
	@Idempotent
	@Operation(operationId = "generateTimetable",
			summary = "Start the generator on a DRAFT version: it fills the draft from the school's weekly requirements, bell schedule, rooms and teachers' unavailable periods in the background (poll the job). Locked lessons are kept (see existing). One run per school at a time. 403 timetable.generator_disabled; 409 timetable.version_not_draft / generator_running; 400 timetable.generator_options_invalid; 429 timetable.generator_rate_limited")
	public JobView generate(@PathVariable UUID schoolId, @PathVariable UUID versionId, @Valid @RequestBody(required = false) GenerateRequest r) {
		CurrentUser user = CurrentUser.require();
		this.access.requireGenerator(user, schoolId);
		return this.generation.start(user, schoolId, versionId, r);
	}

	@GetMapping("/versions/{versionId}/generation-jobs")
	@Operation(operationId = "listTimetableGenerationJobs", summary = "The latest generation runs on a version, newest first")
	public List<JobView> jobs(@PathVariable UUID schoolId, @PathVariable UUID versionId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.generation.list(schoolId, versionId);
	}

	@GetMapping("/generation-jobs/{jobId}")
	@Operation(operationId = "getTimetableGenerationJob",
			summary = "A generation run: status, progress, and when finished the summary (placed and unplaced lessons with reasons, the score). 404 timetable.generation_job_not_found")
	public JobView job(@PathVariable UUID schoolId, @PathVariable UUID jobId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.generation.get(schoolId, jobId);
	}

	@PostMapping("/generation-jobs/{jobId}/cancel")
	@Operation(operationId = "cancelTimetableGeneration",
			summary = "Cancel a queued or running generation: nothing is written to the draft. 409 timetable.generation_not_cancellable once it has ended")
	public JobView cancel(@PathVariable UUID schoolId, @PathVariable UUID jobId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.generation.cancel(schoolId, jobId);
	}

}
