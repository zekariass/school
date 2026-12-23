package com.nemaz.school.timetable.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.timetable.application.CoverageService;
import com.nemaz.school.timetable.application.EntryService;
import com.nemaz.school.timetable.application.TimetableAccess;
import com.nemaz.school.timetable.application.TimetableModels.ClassCoverage;
import com.nemaz.school.timetable.application.TimetableModels.CopyVersionRequest;
import com.nemaz.school.timetable.application.TimetableModels.EntryCheckRequest;
import com.nemaz.school.timetable.application.TimetableModels.EntryCheckView;
import com.nemaz.school.timetable.application.TimetableModels.EntryRequest;
import com.nemaz.school.timetable.application.TimetableModels.EntryView;
import com.nemaz.school.timetable.application.TimetableModels.PublishRequest;
import com.nemaz.school.timetable.application.TimetableModels.VersionRenameRequest;
import com.nemaz.school.timetable.application.TimetableModels.VersionRequest;
import com.nemaz.school.timetable.application.TimetableModels.VersionStatus;
import com.nemaz.school.timetable.application.TimetableModels.VersionView;
import com.nemaz.school.timetable.application.VersionService;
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
 * The builder: timetable versions, their lessons, the clash check and the coverage check, copying and publishing. Everything here
 * needs {@code school.timetable.manage} (404 for a caller who cannot see the school, 403 for a member without the permission, 403
 * {@code timetable.feature_disabled} when the school has no timetable); what everybody else reads is the published timetable
 * through the lesson views.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/timetable/versions")
@Tag(name = "timetable")
public class TimetableVersionController {

	private final TimetableAccess access;

	private final VersionService versions;

	private final EntryService entries;

	private final CoverageService coverage;

	TimetableVersionController(TimetableAccess access, VersionService versions, EntryService entries, CoverageService coverage) {
		this.access = access;
		this.versions = versions;
		this.entries = entries;
		this.coverage = coverage;
	}

	@GetMapping
	@Operation(operationId = "listTimetableVersions",
			summary = "The school's timetable versions, newest first within each academic year, optionally by status or academic year")
	public List<VersionView> list(@PathVariable UUID schoolId, @RequestParam(required = false) VersionStatus status,
			@RequestParam(required = false) UUID academicYearId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.versions.list(schoolId, status, academicYearId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createTimetableVersion",
			summary = "Create an empty DRAFT version for an academic year with the bell schedule it will use. 400 timetable.bell_schedule_invalid / academic_year_invalid / academic_period_invalid / campus_invalid")
	public VersionView create(@PathVariable UUID schoolId, @Valid @RequestBody VersionRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.versions.create(schoolId, r);
	}

	@GetMapping("/{versionId}")
	@Operation(operationId = "getTimetableVersion", summary = "One version with its lesson count")
	public VersionView get(@PathVariable UUID schoolId, @PathVariable UUID versionId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.versions.get(schoolId, versionId);
	}

	@PatchMapping("/{versionId}")
	@Operation(operationId = "renameTimetableVersion", summary = "Rename a DRAFT version. 409 timetable.version_not_draft")
	public VersionView rename(@PathVariable UUID schoolId, @PathVariable UUID versionId, @Valid @RequestBody VersionRenameRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.versions.rename(schoolId, versionId, r.name());
	}

	@DeleteMapping("/{versionId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteTimetableVersion", summary = "Delete a DRAFT version with its lessons. 409 timetable.version_not_draft (a published version is never deleted)")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID versionId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.versions.delete(schoolId, versionId);
	}

	@PostMapping("/{versionId}/copy")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "copyTimetableVersion",
			summary = "Copy a version of any status, with its lessons and teachers, into a new DRAFT: the way to change a published timetable")
	public VersionView copy(@PathVariable UUID schoolId, @PathVariable UUID versionId, @Valid @RequestBody(required = false) CopyVersionRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.versions.copy(schoolId, versionId, r);
	}

	@PostMapping("/{versionId}/publish")
	@Operation(operationId = "publishTimetableVersion",
			summary = "Publish a DRAFT from effectiveFrom (a date in the school's zone: today or later, inside the academic year, later than the version it replaces). The version it replaces becomes SUPERSEDED and ends the day before; a published version never changes again. Tells the teachers of the version. 409 timetable.version_not_draft / version_empty / effective_in_past / effective_outside_year / effective_date_conflict / campus_scope_conflict")
	public VersionView publish(@PathVariable UUID schoolId, @PathVariable UUID versionId, @Valid @RequestBody PublishRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.versions.publish(schoolId, versionId, r);
	}

	@GetMapping("/{versionId}/coverage")
	@Operation(operationId = "getTimetableCoverage",
			summary = "The coverage check: per class (or the given one), the periods placed per subject against the weekly periods required, the daily limit, a missing double period, and lessons without a teacher")
	public List<ClassCoverage> coverage(@PathVariable UUID schoolId, @PathVariable UUID versionId, @RequestParam(required = false) UUID classId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.coverage.coverage(schoolId, versionId, classId);
	}

	// --- lessons ----------------------------------------------------------------------------------

	@GetMapping("/{versionId}/entries")
	@Operation(operationId = "listTimetableEntries",
			summary = "The lessons of a version (any status), by weekday and period, optionally of one class, teacher, room or weekday")
	public List<EntryView> entries(@PathVariable UUID schoolId, @PathVariable UUID versionId, @RequestParam(required = false) UUID classId,
			@RequestParam(required = false) UUID teacherId, @RequestParam(required = false) UUID roomId,
			@RequestParam(required = false) Integer weekday) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.entries.list(schoolId, versionId, classId, teacherId, roomId, weekday);
	}

	@PostMapping("/{versionId}/entries")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createTimetableEntry",
			summary = "Place a lesson in a DRAFT version. 409 timetable.clash_class / clash_teacher / clash_room (the clashes are in the problem's 'clashes' member), timetable.teacher_unavailable (a teacher is marked unavailable in that period, listed in the problem's 'unavailable' member; send acknowledgeUnavailable=true to place it anyway), timetable.version_not_draft; 400 timetable.class_invalid / subject_invalid / period_invalid / room_invalid / teacher_invalid / teachers_invalid")
	public EntryView create(@PathVariable UUID schoolId, @PathVariable UUID versionId, @Valid @RequestBody EntryRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.entries.create(schoolId, versionId, r);
	}

	@PostMapping("/{versionId}/entries/check")
	@Operation(operationId = "checkTimetableEntry",
			summary = "Ask what a lesson would collide with (the class, a teacher or the room in the same weekday and period) without writing anything; entryId names the lesson being moved. Same validation errors as placing a lesson, but a clash is the answer (ok=false), not an error; a teacher marked unavailable in that period is listed in 'unavailable' (ok stays true)")
	public EntryCheckView check(@PathVariable UUID schoolId, @PathVariable UUID versionId, @Valid @RequestBody EntryCheckRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.entries.check(schoolId, versionId, r);
	}

	@GetMapping("/{versionId}/entries/{entryId}")
	@Operation(operationId = "getTimetableEntry", summary = "One lesson with its teachers")
	public EntryView entry(@PathVariable UUID schoolId, @PathVariable UUID versionId, @PathVariable UUID entryId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.entries.get(schoolId, versionId, entryId);
	}

	@PutMapping("/{versionId}/entries/{entryId}")
	@Operation(operationId = "replaceTimetableEntry",
			summary = "Replace a lesson of a DRAFT version: move it to another weekday or period, change its subject, room or teachers (same rules, clashes and 409 timetable.teacher_unavailable as placing one)")
	public EntryView replace(@PathVariable UUID schoolId, @PathVariable UUID versionId, @PathVariable UUID entryId,
			@Valid @RequestBody EntryRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.entries.replace(schoolId, versionId, entryId, r);
	}

	@DeleteMapping("/{versionId}/entries/{entryId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteTimetableEntry", summary = "Remove a lesson from a DRAFT version")
	public void deleteEntry(@PathVariable UUID schoolId, @PathVariable UUID versionId, @PathVariable UUID entryId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.entries.delete(schoolId, versionId, entryId);
	}

}
