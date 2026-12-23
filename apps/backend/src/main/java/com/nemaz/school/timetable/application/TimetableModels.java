package com.nemaz.school.timetable.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The requests, views and enumerations of the timetable API. Names are unique across the OpenAPI document. */
public final class TimetableModels {

	private TimetableModels() {
	}

	// --- enumerations ----------------------------------------------------------------------------

	public enum PeriodKind {

		LESSON, BREAK, LUNCH, ASSEMBLY

	}

	public enum ScheduleStatus {

		ACTIVE, ARCHIVED

	}

	public enum RoomType {

		CLASSROOM, LAB, LIBRARY, HALL, SPORTS, OTHER

	}

	public enum VersionStatus {

		DRAFT, PUBLISHED, SUPERSEDED, ARCHIVED

	}

	public enum EntryTeacherRole {

		LEAD, CO

	}

	public enum OverrideType {

		SUBSTITUTE, CANCELLED, ROOM_CHANGE

	}

	/** Why a lesson changed: a code only, never shown to families. */
	public enum OverrideReason {

		ABSENCE, EVENT, EXAM, OTHER

	}

	public enum LessonStatus {

		SCHEDULED, CANCELLED, SUBSTITUTED, ROOM_CHANGED

	}

	public enum ClashKind {

		CLASS, TEACHER, ROOM

	}

	// --- bell schedules ---------------------------------------------------------------------------

	@Schema(name = "TimetableBellPeriodRequest", description = "One period of a bell schedule: its number (1 to 20, unique in the schedule), kind, start and end as wall-clock times in the school's (or campus's) zone, and optional names per language")
	public record BellPeriodRequest(@NotNull(message = "validation.required") @Min(1) @Max(20) Integer periodNo, PeriodKind kind,
			@NotNull(message = "validation.required") LocalTime startsAt, @NotNull(message = "validation.required") LocalTime endsAt,
			@Size(max = 10) Map<String, @Size(max = 60) String> labels) {
	}

	@Schema(name = "TimetableBellPeriodUpdateRequest", description = "Changes a period; absent fields stay")
	public record BellPeriodUpdateRequest(@Min(1) @Max(20) Integer periodNo, PeriodKind kind, LocalTime startsAt, LocalTime endsAt,
			@Size(max = 10) Map<String, @Size(max = 60) String> labels) {
	}

	@Schema(name = "TimetableBellScheduleRequest", description = "A new bell schedule, optionally with its periods. campusId narrows it to a campus; makeDefault makes it the default of its campus (or of the whole school)")
	public record BellScheduleRequest(@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.tooLong") String name,
			UUID campusId, UUID academicYearId, Boolean makeDefault, @Size(max = 20) List<@Valid BellPeriodRequest> periods) {
	}

	@Schema(name = "TimetableBellScheduleUpdateRequest", description = "Renames, makes default or archives a bell schedule; absent fields stay")
	public record BellScheduleUpdateRequest(@Size(max = 100, message = "validation.tooLong") String name, Boolean makeDefault,
			ScheduleStatus status) {
	}

	@Schema(name = "TimetableBellPeriod")
	public record BellPeriodView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int periodNo,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) PeriodKind kind,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalTime startsAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalTime endsAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> labels) {
	}

	@Schema(name = "TimetableBellSchedule")
	public record BellScheduleView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id, UUID campusId, UUID academicYearId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean defaultSchedule,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ScheduleStatus status,
			@Schema(description = "True when a published timetable uses it: its periods cannot change any more", requiredMode = Schema.RequiredMode.REQUIRED) boolean frozen,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<BellPeriodView> periods) {
	}

	// --- rooms ------------------------------------------------------------------------------------

	@Schema(name = "TimetableRoomRequest")
	public record RoomRequest(@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.tooLong") String name,
			UUID campusId, RoomType roomType, @Min(1) @Max(2000) Integer capacity) {
	}

	@Schema(name = "TimetableRoomUpdateRequest", description = "Changes a room; absent fields stay. A room is deactivated (active=false), never deleted")
	public record RoomUpdateRequest(@Size(max = 100, message = "validation.tooLong") String name, UUID campusId, RoomType roomType,
			@Min(1) @Max(2000) Integer capacity, Boolean active) {
	}

	@Schema(name = "TimetableRoom")
	public record RoomView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id, UUID campusId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) RoomType roomType, Integer capacity,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean active) {
	}

	// --- subject period requirements -----------------------------------------------------------------

	@Schema(name = "TimetableRequirementRequest", description = "Sets the weekly periods a class needs for a subject (one row per class and subject: a second call replaces it). maxPerDay defaults to 2")
	public record RequirementRequest(@NotNull(message = "validation.required") UUID classId,
			@NotNull(message = "validation.required") UUID subjectId, UUID teacherId,
			@NotNull(message = "validation.required") @Min(1) @Max(20) Integer periodsPerWeek, @Min(1) @Max(8) Integer maxPerDay,
			Boolean needsDouble, RoomType roomType) {
	}

	@Schema(name = "TimetableRequirement")
	public record RequirementView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, UUID teacherId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int periodsPerWeek,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int maxPerDay,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean needsDouble, RoomType roomType) {
	}

	// --- versions -----------------------------------------------------------------------------------

	@Schema(name = "TimetableVersionRequest", description = "A new DRAFT version for an academic year with the bell schedule it uses (the schedule cannot change later). campusId limits it to one campus: its classes only")
	public record VersionRequest(@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.tooLong") String name,
			@NotNull(message = "validation.required") UUID academicYearId, UUID academicPeriodId,
			@NotNull(message = "validation.required") UUID bellScheduleId, UUID campusId) {
	}

	@Schema(name = "TimetableVersionRenameRequest")
	public record VersionRenameRequest(@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.tooLong") String name) {
	}

	@Schema(name = "TimetableCopyRequest", description = "Copies a version (any status) with all its lessons into a new DRAFT; name defaults to the source's name")
	public record CopyVersionRequest(@Size(max = 100, message = "validation.tooLong") String name) {
	}

	@Schema(name = "TimetablePublishRequest", description = "Publishes a DRAFT. effectiveFrom is a date in the school's zone, not before today and inside the academic year, and later than the effective date of the version it replaces")
	public record PublishRequest(@NotNull(message = "validation.required") LocalDate effectiveFrom) {
	}

	@Schema(name = "TimetableVersion")
	public record VersionView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id, UUID campusId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID academicYearId, UUID academicPeriodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID bellScheduleId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNo,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) VersionStatus status,
			@Schema(description = "First day it applies (school-local date); absent on a DRAFT") LocalDate effectiveFrom,
			@Schema(description = "Last day it applies; the end of the academic year until a later version supersedes it") LocalDate effectiveTo,
			UUID publishedBy, Instant publishedAt, @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int entryCount) {
	}

	// --- entries ------------------------------------------------------------------------------------

	@Schema(name = "TimetableEntryTeacherRequest")
	public record EntryTeacherRequest(@NotNull(message = "validation.required") UUID teacherId, EntryTeacherRole role) {
	}

	@Schema(name = "TimetableEntryRequest", description = """
			A lesson of a DRAFT version: a class has a subject in a period (a LESSON period of the version's bell schedule) on a weekday (1 = Monday to 7), \
			optionally in a room and with up to four teachers (at most one LEAD; the first is the LEAD when no role is given). A class, a teacher and a \
			room can each be in one place per weekday and period: a clash is 409 timetable.clash_class, timetable.clash_teacher or timetable.clash_room, \
			with the clashes in the problem's 'clashes' member. A teacher the school marked unavailable in that period (teacher availability, M38) \
			is a 409 timetable.teacher_unavailable with the slots in the problem's 'unavailable' member, unless acknowledgeUnavailable is true \
			(the school knows better: the lesson is then placed). PUT replaces the lesson (this is how a lesson is moved).""")
	public record EntryRequest(@NotNull(message = "validation.required") UUID classId,
			@NotNull(message = "validation.required") UUID subjectId, UUID roomId,
			@NotNull(message = "validation.required") @Min(1) @Max(7) Integer weekday,
			@NotNull(message = "validation.required") UUID periodId, @Size(max = 4) List<@Valid EntryTeacherRequest> teachers,
			@Schema(description = "True places the lesson although a teacher is marked unavailable in that period; absent or false refuses it with 409 timetable.teacher_unavailable") Boolean acknowledgeUnavailable) {
	}

	@Schema(name = "TimetableEntryCheckRequest", description = "The same as a lesson, plus the id of the lesson being moved (it does not clash with itself). Writes nothing")
	public record EntryCheckRequest(UUID entryId, @NotNull(message = "validation.required") UUID classId,
			@NotNull(message = "validation.required") UUID subjectId, UUID roomId,
			@NotNull(message = "validation.required") @Min(1) @Max(7) Integer weekday,
			@NotNull(message = "validation.required") UUID periodId, @Size(max = 4) List<@Valid EntryTeacherRequest> teachers) {
	}

	@Schema(name = "TimetableEntryTeacher")
	public record EntryTeacherView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID teacherId, String displayName,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) EntryTeacherRole role) {
	}

	@Schema(name = "TimetableEntry")
	public record EntryView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID versionId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, UUID roomId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int weekday,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID periodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<EntryTeacherView> teachers,
			@Schema(description = "A locked lesson: the generator keeps it where it is (M38). Copying a version keeps the lock", requiredMode = Schema.RequiredMode.REQUIRED) boolean locked) {
	}

	@Schema(name = "TimetableClash", description = "What a lesson would collide with: another lesson of the class, a teacher or the room in the same weekday and period")
	public record Clash(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ClashKind kind,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID entryId, UUID teacherId) {
	}

	@Schema(name = "TimetableUnavailableTeacher", description = "A teacher the school marked unavailable in the lesson's weekday and period (periodNo is absent when the whole day is marked)")
	public record UnavailableTeacher(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID teacherId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int weekday, Integer periodNo) {
	}

	@Schema(name = "TimetableEntryCheck", description = "ok is true when nothing clashes (a teacher's unavailability is a warning: see 'unavailable', it does not change ok)")
	public record EntryCheckView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean ok,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Clash> clashes,
			@Schema(description = "Teachers of the lesson that are marked unavailable in that period; placing the lesson needs acknowledgeUnavailable", requiredMode = Schema.RequiredMode.REQUIRED) List<UnavailableTeacher> unavailable) {
	}

	// --- coverage -----------------------------------------------------------------------------------

	public enum CoverageStatus {

		/** Placed exactly as many as required. */
		COMPLETE,
		/** Fewer than required. */
		SHORT,
		/** More than required, or a subject with no requirement at all. */
		EXTRA

	}

	@Schema(name = "TimetableCoverageRow")
	public record CoverageRow(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, String subjectName,
			@Schema(description = "Periods per week the requirement asks for (0 when the subject has no requirement)", requiredMode = Schema.RequiredMode.REQUIRED) int required,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int placed,
			@Schema(description = "The most lessons of the subject on one day", requiredMode = Schema.RequiredMode.REQUIRED) int busiestDay,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int maxPerDay,
			@Schema(description = "More lessons on one day than maxPerDay allows", requiredMode = Schema.RequiredMode.REQUIRED) boolean overMaxPerDay,
			@Schema(description = "The requirement needs a double period and no two consecutive lessons of the subject exist on one day", requiredMode = Schema.RequiredMode.REQUIRED) boolean doubleMissing,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) CoverageStatus status) {
	}

	@Schema(name = "TimetableClassCoverage")
	public record ClassCoverage(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CoverageRow> subjects,
			@Schema(description = "Lessons of the class without any teacher", requiredMode = Schema.RequiredMode.REQUIRED) int lessonsWithoutTeacher,
			@Schema(description = "Every requirement complete, no extra lessons, no limit broken, no lesson without a teacher", requiredMode = Schema.RequiredMode.REQUIRED) boolean complete) {
	}

	// --- overrides ----------------------------------------------------------------------------------

	@Schema(name = "TimetableOverrideRequest", description = """
			Changes one lesson on one date (today or later, a date the lesson's version applies to and on the lesson's weekday): a SUBSTITUTE \
			(substituteTeacherId), a CANCELLED lesson, or a ROOM_CHANGE (roomId). reasonCode is a code for the school's records and is never shown \
			to families. Notifies the substitute and the class's guardians that a lesson changed (never why).""")
	public record OverrideRequest(@NotNull(message = "validation.required") UUID entryId,
			@NotNull(message = "validation.required") LocalDate onDate, @NotNull(message = "validation.required") OverrideType type,
			UUID substituteTeacherId, UUID roomId, OverrideReason reasonCode) {
	}

	@Schema(name = "TimetableOverride")
	public record OverrideView(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID entryId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate onDate,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) OverrideType type, UUID substituteTeacherId, UUID roomId,
			OverrideReason reasonCode, UUID createdBy) {
	}

	// --- lessons (what viewers read) -----------------------------------------------------------------

	@Schema(name = "TimetableLesson", description = "One lesson on one date, after the date's override (if any). Times are in the school's (or campus's) zone")
	public record Lesson(@Schema(description = "entryId@date, stable for the lesson on that date", requiredMode = Schema.RequiredMode.REQUIRED) String id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID entryId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID versionId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate date,
			@Schema(description = "1 = Monday", requiredMode = Schema.RequiredMode.REQUIRED) int weekday,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID periodId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int periodNo,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, String> periodLabels,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalTime startsAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalTime endsAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant startAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant endAt,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID subjectId, String subjectName, UUID roomId, String roomName,
			@Schema(description = "The teachers of the lesson in the timetable (not the substitute)", requiredMode = Schema.RequiredMode.REQUIRED) List<EntryTeacherView> teachers,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LessonStatus status,
			@Schema(description = "SUBSTITUTED lessons: who takes the lesson on this date") UUID substituteTeacherId, String substituteName) {
	}

	@Schema(name = "TimetableWeek", description = "The lessons of a window of dates (inclusive), ordered by date, start time and class")
	public record LessonList(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate from,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate to,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone, UUID classId, String className,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Lesson> lessons,
			@Schema(description = "The window held more lessons than the server returns: ask for a shorter one", requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated) {
	}

	@Schema(name = "TimetableCapabilities")
	public record Capabilities(@Schema(description = "The school has the timetable switched on", requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled,
			@Schema(description = "The caller builds, publishes and overrides (school.timetable.manage)", requiredMode = Schema.RequiredMode.REQUIRED) boolean canManage,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String timeZone,
			@Schema(description = "The generator is offered: the timetable is on, the caller manages it and the school's setting timetable.generator.enabled is on", requiredMode = Schema.RequiredMode.REQUIRED) boolean generatorEnabled) {
	}

}
