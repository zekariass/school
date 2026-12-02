package com.nemaz.school.timetable.api;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.timetable.application.OverrideService;
import com.nemaz.school.timetable.application.TimetableAccess;
import com.nemaz.school.timetable.application.TimetableModels.OverrideRequest;
import com.nemaz.school.timetable.application.TimetableModels.OverrideView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Per-date changes of a published lesson: a substitute, a cancelled lesson, another room. {@code school.timetable.manage} only. */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/timetable/overrides")
@Tag(name = "timetable")
public class TimetableOverrideController {

	private final TimetableAccess access;

	private final OverrideService overrides;

	TimetableOverrideController(TimetableAccess access, OverrideService overrides) {
		this.access = access;
		this.overrides = overrides;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createTimetableOverride",
			summary = "Change one lesson on one date: SUBSTITUTE (substituteTeacherId), CANCELLED, or ROOM_CHANGE (roomId). The date is today or later, inside the days the lesson's version applies to, on the lesson's weekday. Tells the substitute and the class's guardians that a lesson changed (never why; reasonCode stays in the school's records). 404 timetable.entry_not_found; 409 timetable.version_not_published / override_in_past / override_outside_effect / override_exists / substitute_busy / room_busy; 400 timetable.substitute_invalid / room_invalid / override_invalid / override_weekday_mismatch")
	public OverrideView create(@PathVariable UUID schoolId, @Valid @RequestBody OverrideRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.overrides.create(schoolId, r);
	}

	@GetMapping
	@Operation(operationId = "listTimetableOverrides",
			summary = "The overrides between two dates (default: today and the next 30 days; at most 92 days), optionally of one class, by date")
	public List<OverrideView> list(@PathVariable UUID schoolId, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, @RequestParam(required = false) UUID classId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.overrides.list(schoolId, from, to, classId);
	}

	@DeleteMapping("/{overrideId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteTimetableOverride",
			summary = "Take an override back (today or a later date): the lesson is as published again. Tells the same people that a lesson changed. 409 timetable.override_in_past")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID overrideId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.overrides.delete(schoolId, overrideId);
	}

}
