package com.nemaz.school.timetable.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.timetable.application.BellScheduleService;
import com.nemaz.school.timetable.application.RequirementService;
import com.nemaz.school.timetable.application.RoomService;
import com.nemaz.school.timetable.application.TimetableAccess;
import com.nemaz.school.timetable.application.TimetableModels.BellPeriodRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellPeriodUpdateRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellScheduleRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellScheduleUpdateRequest;
import com.nemaz.school.timetable.application.TimetableModels.BellScheduleView;
import com.nemaz.school.timetable.application.TimetableModels.RequirementRequest;
import com.nemaz.school.timetable.application.TimetableModels.RequirementView;
import com.nemaz.school.timetable.application.TimetableModels.RoomRequest;
import com.nemaz.school.timetable.application.TimetableModels.RoomUpdateRequest;
import com.nemaz.school.timetable.application.TimetableModels.RoomView;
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
 * Bell schedules and periods, rooms and the weekly period requirements of a school's timetable. Reading is open to the school's
 * members; writing needs {@code school.timetable.manage}. A caller who cannot see the school gets 404, a member without the
 * permission 403, and a school without the timetable 403 {@code timetable.feature_disabled}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/timetable")
@Tag(name = "timetable")
public class TimetableSetupController {

	private final TimetableAccess access;

	private final BellScheduleService schedules;

	private final RoomService rooms;

	private final RequirementService requirements;

	TimetableSetupController(TimetableAccess access, BellScheduleService schedules, RoomService rooms, RequirementService requirements) {
		this.access = access;
		this.schedules = schedules;
		this.rooms = rooms;
		this.requirements = requirements;
	}

	// --- bell schedules ---------------------------------------------------------------------------

	@GetMapping("/bell-schedules")
	@Operation(operationId = "listBellSchedules",
			summary = "The school's bell schedules with their periods; frozen says that a published timetable uses the schedule (members of the school)")
	public List<BellScheduleView> bellSchedules(@PathVariable UUID schoolId) {
		this.access.requireMember(CurrentUser.require(), schoolId);
		return this.schedules.list(schoolId);
	}

	@PostMapping("/bell-schedules")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createBellSchedule",
			summary = "Create a bell schedule, optionally with its periods; makeDefault makes it the default of its campus (or of the school). 400 timetable.period_times_invalid / campus_invalid / academic_year_invalid, 409 timetable.period_no_taken / period_overlap")
	public BellScheduleView createBellSchedule(@PathVariable UUID schoolId, @Valid @RequestBody BellScheduleRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schedules.create(schoolId, r);
	}

	@GetMapping("/bell-schedules/{scheduleId}")
	@Operation(operationId = "getBellSchedule", summary = "One bell schedule with its periods")
	public BellScheduleView bellSchedule(@PathVariable UUID schoolId, @PathVariable UUID scheduleId) {
		this.access.requireMember(CurrentUser.require(), schoolId);
		return this.schedules.get(schoolId, scheduleId);
	}

	@PatchMapping("/bell-schedules/{scheduleId}")
	@Operation(operationId = "updateBellSchedule", summary = "Rename, make default or archive a bell schedule (absent fields stay)")
	public BellScheduleView updateBellSchedule(@PathVariable UUID schoolId, @PathVariable UUID scheduleId,
			@Valid @RequestBody BellScheduleUpdateRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schedules.update(schoolId, scheduleId, r);
	}

	@PostMapping("/bell-schedules/{scheduleId}/periods")
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "addBellPeriod",
			summary = "Add a period (number 1 to 20, unique in the schedule; it may not overlap another period). 409 timetable.bell_schedule_in_use once a published timetable uses the schedule")
	public BellScheduleView addPeriod(@PathVariable UUID schoolId, @PathVariable UUID scheduleId, @Valid @RequestBody BellPeriodRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schedules.addPeriod(schoolId, scheduleId, r);
	}

	@PatchMapping("/bell-schedules/{scheduleId}/periods/{periodId}")
	@Operation(operationId = "updateBellPeriod", summary = "Change a period (same rules as adding one; absent fields stay)")
	public BellScheduleView updatePeriod(@PathVariable UUID schoolId, @PathVariable UUID scheduleId, @PathVariable UUID periodId,
			@Valid @RequestBody BellPeriodUpdateRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.schedules.updatePeriod(schoolId, scheduleId, periodId, r);
	}

	@DeleteMapping("/bell-schedules/{scheduleId}/periods/{periodId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteBellPeriod", summary = "Delete a period; 409 timetable.period_in_use when a lesson uses it")
	public void deletePeriod(@PathVariable UUID schoolId, @PathVariable UUID scheduleId, @PathVariable UUID periodId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.schedules.deletePeriod(schoolId, scheduleId, periodId);
	}

	// --- rooms ------------------------------------------------------------------------------------

	@GetMapping("/rooms")
	@Operation(operationId = "listTimetableRooms", summary = "The school's rooms, active first (members of the school)")
	public List<RoomView> rooms(@PathVariable UUID schoolId) {
		this.access.requireMember(CurrentUser.require(), schoolId);
		return this.rooms.list(schoolId);
	}

	@PostMapping("/rooms")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createTimetableRoom", summary = "Add a room (the name is unique among the active rooms). 409 timetable.room_name_taken")
	public RoomView createRoom(@PathVariable UUID schoolId, @Valid @RequestBody RoomRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.rooms.create(schoolId, r);
	}

	@PatchMapping("/rooms/{roomId}")
	@Operation(operationId = "updateTimetableRoom", summary = "Change a room or deactivate it (active=false); rooms are never deleted")
	public RoomView updateRoom(@PathVariable UUID schoolId, @PathVariable UUID roomId, @Valid @RequestBody RoomUpdateRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.rooms.update(schoolId, roomId, r);
	}

	// --- subject period requirements ------------------------------------------------------------------

	@GetMapping("/requirements")
	@Operation(operationId = "listPeriodRequirements",
			summary = "The weekly periods each class needs per subject, optionally of one class (members of the school)")
	public List<RequirementView> requirements(@PathVariable UUID schoolId, @RequestParam(required = false) UUID classId) {
		this.access.requireMember(CurrentUser.require(), schoolId);
		return this.requirements.list(schoolId, classId);
	}

	@PutMapping("/requirements")
	@Operation(operationId = "setPeriodRequirement",
			summary = "Set the weekly periods a class needs for one of its subjects (replaces the earlier one for that class and subject). 400 timetable.class_invalid / subject_invalid / teacher_invalid")
	public RequirementView setRequirement(@PathVariable UUID schoolId, @Valid @RequestBody RequirementRequest r) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		return this.requirements.set(schoolId, r);
	}

	@DeleteMapping("/requirements/{requirementId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deletePeriodRequirement", summary = "Remove a requirement")
	public void deleteRequirement(@PathVariable UUID schoolId, @PathVariable UUID requirementId) {
		this.access.requireManage(CurrentUser.require(), schoolId);
		this.requirements.delete(schoolId, requirementId);
	}

}
