package com.nemaz.school.timetable.api;

import java.time.LocalDate;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.timetable.application.TimetableModels.Capabilities;
import com.nemaz.school.timetable.application.TimetableModels.LessonList;
import com.nemaz.school.timetable.application.TimetableViews;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What people read of the published timetable: the lessons of real dates, after the day's override. A class's week is open to
 * whoever may view the class (and to timetable managers); "my" lessons to members of the school (a guardian names the child);
 * a teacher's or a room's lessons to managers (a teacher reads their own). Drafts are never served here.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}")
@Tag(name = "timetable")
public class TimetableViewController {

	private final TimetableViews views;

	TimetableViewController(TimetableViews views) {
		this.views = views;
	}

	@GetMapping("/timetable/capabilities")
	@Operation(operationId = "getTimetableCapabilities",
			summary = "Whether the school has the timetable switched on, whether the caller manages it, and the school's time zone, for menus. 404 unless the caller belongs to the school or guards one of its students; a school without the timetable answers enabled=false")
	public Capabilities capabilities(@PathVariable UUID schoolId) {
		return this.views.capabilities(CurrentUser.require(), schoolId);
	}

	@GetMapping("/classes/{classId}/timetable")
	@Operation(operationId = "getClassTimetable",
			summary = "The week (Monday to Sunday) containing date (default today) of a class, as lessons of real dates after the day's override. Whoever may view the class (its teachers and students, class managers, guardians of its students) or manages the timetable. 404 class.not_found, 403 timetable.feature_disabled")
	public LessonList classWeek(@PathVariable UUID schoolId, @PathVariable UUID classId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return this.views.classWeek(CurrentUser.require(), schoolId, classId, date);
	}

	@GetMapping("/timetable/my")
	@Operation(operationId = "getMyTimetable",
			summary = "The caller's own lessons between two dates (default: the next 7 days; at most 42): those they teach or take over as a substitute and those of the classes they study in. A guardian names a child (studentId: ACTIVE link, not custody-restricted, academics allowed) and gets that child's classes only; anything else is 404 timetable.student_not_found")
	public LessonList mine(@PathVariable UUID schoolId, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) UUID studentId) {
		return this.views.mine(CurrentUser.require(), schoolId, from, to, studentId);
	}

	@GetMapping("/timetable/teachers/{teacherId}")
	@Operation(operationId = "getTeacherTimetable",
			summary = "One teacher's lessons and substitutions between two dates (default: the next 7 days; at most 42): the teacher themself or a timetable manager")
	public LessonList teacher(@PathVariable UUID schoolId, @PathVariable UUID teacherId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return this.views.teacher(CurrentUser.require(), schoolId, teacherId, from, to);
	}

	@GetMapping("/timetable/rooms/{roomId}/lessons")
	@Operation(operationId = "getRoomTimetable",
			summary = "The lessons held in one room between two dates (default: the next 7 days; at most 42), room changes included: timetable managers")
	public LessonList room(@PathVariable UUID schoolId, @PathVariable UUID roomId,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return this.views.room(CurrentUser.require(), schoolId, roomId, from, to);
	}

}
