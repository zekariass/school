import type { components } from "@school/api-client";
import type { QueryClient } from "@tanstack/react-query";
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type Capabilities = S["TimetableCapabilities"];
export type BellSchedule = S["TimetableBellSchedule"];
export type BellPeriod = S["TimetableBellPeriod"];
export type BellPeriodRequest = S["TimetableBellPeriodRequest"];
export type BellPeriodUpdate = S["TimetableBellPeriodUpdateRequest"];
export type Room = S["TimetableRoom"];
export type RoomRequest = S["TimetableRoomRequest"];
export type RoomUpdate = S["TimetableRoomUpdateRequest"];
export type Requirement = S["TimetableRequirement"];
export type RequirementRequest = S["TimetableRequirementRequest"];
export type Version = S["TimetableVersion"];
export type VersionRequest = S["TimetableVersionRequest"];
export type Entry = S["TimetableEntry"];
export type EntryRequest = S["TimetableEntryRequest"];
export type EntryCheckRequest = S["TimetableEntryCheckRequest"];
export type EntryCheck = S["TimetableEntryCheck"];
export type EntryTeacher = S["TimetableEntryTeacher"];
export type EntryTeacherRequest = S["TimetableEntryTeacherRequest"];
export type Clash = S["TimetableClash"];
export type UnavailableTeacher = S["TimetableUnavailableTeacher"];
export type ClassCoverage = S["TimetableClassCoverage"];
export type CoverageRow = S["TimetableCoverageRow"];
export type Lesson = S["TimetableLesson"];
export type Week = S["TimetableWeek"];
export type Override = S["TimetableOverride"];
export type OverrideRequest = S["TimetableOverrideRequest"];
export type GenerateRequest = S["TimetableGenerateRequest"];
export type GenerationJob = S["TimetableGenerationJob"];
export type GenerationSummary = S["TimetableGenerationSummary"];
export type UnplacedLessons = S["TimetableUnplacedLessons"];
export type TeacherAvailability = S["TimetableTeacherAvailability"];
export type AvailabilityRequest = S["TimetableAvailabilityRequest"];
export type PeriodKind = BellPeriod["kind"];
export type RoomType = Room["roomType"];
export type VersionStatus = Version["status"];

/**
 * How long a timetable query stays in memory after its screen is left. Lessons name teachers and, for a guardian, the
 * child's classes: memory only (never storage, never a URL).
 */
export const TIMETABLE_GC_MS = 5 * 60_000;

const api = () => getBrowserApi();

/**
 * What a placed, changed, moved or removed lesson makes stale: the lessons, the coverage, the list of timetables and the
 * timetable itself (its lesson count decides whether it can be published). The clash check of a closing dialog is left alone.
 */
export function refreshAfterLessonChange(client: QueryClient, schoolId: string, versionId: string) {
  return Promise.all([
    client.invalidateQueries({ queryKey: tk.version(schoolId, versionId), exact: true }),
    ...[tk.entries(schoolId, versionId), tk.coverage(schoolId, versionId), tk.versions(schoolId)].map((queryKey) => client.invalidateQueries({ queryKey })),
  ]);
}

/** Query keys, all under the school's own key. */
export const tk = {
  all: (schoolId: string) => ["school", schoolId, "timetable"] as const,
  capabilities: (schoolId: string) => ["school", schoolId, "timetable", "capabilities"] as const,
  schedules: (schoolId: string) => ["school", schoolId, "timetable", "bell-schedules"] as const,
  rooms: (schoolId: string) => ["school", schoolId, "timetable", "rooms"] as const,
  requirements: (schoolId: string, classId: string) => ["school", schoolId, "timetable", "requirements", classId] as const,
  versions: (schoolId: string) => ["school", schoolId, "timetable", "versions"] as const,
  /** Every opened timetable with its lessons and coverage (a changed requirement changes their coverage). */
  allVersionDetails: (schoolId: string) => ["school", schoolId, "timetable", "version"] as const,
  version: (schoolId: string, versionId: string) => ["school", schoolId, "timetable", "version", versionId] as const,
  entries: (schoolId: string, versionId: string) => ["school", schoolId, "timetable", "version", versionId, "entries"] as const,
  coverage: (schoolId: string, versionId: string) => ["school", schoolId, "timetable", "version", versionId, "coverage"] as const,
  check: (schoolId: string, versionId: string, body: object) => ["school", schoolId, "timetable", "version", versionId, "check", body] as const,
  /** The latest generator runs on a version (polled while one is going). */
  generationJobs: (schoolId: string, versionId: string) => ["school", schoolId, "timetable", "generation", versionId] as const,
  allGenerationJobs: (schoolId: string) => ["school", schoolId, "timetable", "generation"] as const,
  availability: (schoolId: string) => ["school", schoolId, "timetable", "availability"] as const,
  overrides: (schoolId: string, from: string, to: string) => ["school", schoolId, "timetable", "overrides", from, to] as const,
  allOverrides: (schoolId: string) => ["school", schoolId, "timetable", "overrides"] as const,
  /** Every read of dated lessons: one prefix, so a change can refresh them all. */
  views: (schoolId: string) => ["school", schoolId, "timetable", "view"] as const,
  my: (schoolId: string, from: string, to: string, studentId: string | null) =>
    ["school", schoolId, "timetable", "view", "my", studentId ?? "me", from, to] as const,
  classWeek: (schoolId: string, classId: string, date: string) => ["school", schoolId, "timetable", "view", "class", classId, date] as const,
  teacherWeek: (schoolId: string, teacherId: string, from: string, to: string) =>
    ["school", schoolId, "timetable", "view", "teacher", teacherId, from, to] as const,
  roomWeek: (schoolId: string, roomId: string, from: string, to: string) => ["school", schoolId, "timetable", "view", "room", roomId, from, to] as const,
};

// --- reads ------------------------------------------------------------------------------------------------

export const fetchCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/capabilities", { params: { path: { schoolId } } }));

export const fetchSchedules = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/bell-schedules", { params: { path: { schoolId } } }));

export const fetchRooms = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/rooms", { params: { path: { schoolId } } }));

export const fetchRequirements = async (schoolId: string, classId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/requirements", { params: { path: { schoolId }, query: { classId } } }));

export const fetchVersions = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/versions", { params: { path: { schoolId } } }));

export const fetchVersion = async (schoolId: string, versionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/versions/{versionId}", { params: { path: { schoolId, versionId } } }));

/** Every lesson of a version (the builder filters them on screen: one request serves the class, teacher and room views). */
export const fetchEntries = async (schoolId: string, versionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries", { params: { path: { schoolId, versionId } } }));

export const fetchCoverage = async (schoolId: string, versionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/coverage", { params: { path: { schoolId, versionId } } }));

export const fetchOverrides = async (schoolId: string, from: string, to: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/overrides", { params: { path: { schoolId }, query: { from, to } } }));

export const fetchMyLessons = async (schoolId: string, from: string, to: string, studentId: string | null) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/timetable/my", {
      params: { path: { schoolId }, query: { from, to, ...(studentId ? { studentId } : {}) } },
    }),
  );

export const fetchClassWeek = async (schoolId: string, classId: string, date: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/timetable", { params: { path: { schoolId, classId }, query: { date } } }));

export const fetchTeacherWeek = async (schoolId: string, teacherId: string, from: string, to: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/teachers/{teacherId}", { params: { path: { schoolId, teacherId }, query: { from, to } } }));

export const fetchRoomWeek = async (schoolId: string, roomId: string, from: string, to: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/rooms/{roomId}/lessons", { params: { path: { schoolId, roomId }, query: { from, to } } }));

// --- writes (creates take an Idempotency-Key; the other writes are naturally repeatable) ---------------------

export const createSchedule = async (schoolId: string, body: S["TimetableBellScheduleRequest"], key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/timetable/bell-schedules", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const updateSchedule = async (schoolId: string, scheduleId: string, body: S["TimetableBellScheduleUpdateRequest"]) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}", { params: { path: { schoolId, scheduleId } }, body }));

export const addPeriod = async (schoolId: string, scheduleId: string, body: BellPeriodRequest) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}/periods", { params: { path: { schoolId, scheduleId } }, body }));

export const updatePeriod = async (schoolId: string, scheduleId: string, periodId: string, body: BellPeriodUpdate) =>
  unwrap(
    await api().PATCH("/api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}/periods/{periodId}", {
      params: { path: { schoolId, scheduleId, periodId } },
      body,
    }),
  );

export const deletePeriod = async (schoolId: string, scheduleId: string, periodId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/timetable/bell-schedules/{scheduleId}/periods/{periodId}", {
      params: { path: { schoolId, scheduleId, periodId } },
    }),
  );

export const createRoom = async (schoolId: string, body: RoomRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/timetable/rooms", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const updateRoom = async (schoolId: string, roomId: string, body: RoomUpdate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/timetable/rooms/{roomId}", { params: { path: { schoolId, roomId } }, body }));

export const setRequirement = async (schoolId: string, body: RequirementRequest) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/timetable/requirements", { params: { path: { schoolId } }, body }));

export const deleteRequirement = async (schoolId: string, requirementId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/timetable/requirements/{requirementId}", { params: { path: { schoolId, requirementId } } }));

export const createVersion = async (schoolId: string, body: VersionRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/timetable/versions", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const renameVersion = async (schoolId: string, versionId: string, name: string) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/timetable/versions/{versionId}", { params: { path: { schoolId, versionId } }, body: { name } }));

export const deleteVersion = async (schoolId: string, versionId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/timetable/versions/{versionId}", { params: { path: { schoolId, versionId } } }));

export const copyVersion = async (schoolId: string, versionId: string, name: string | undefined, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/copy", {
      params: { path: { schoolId, versionId } },
      headers: { "Idempotency-Key": key },
      body: name ? { name } : {},
    }),
  );

export const publishVersion = async (schoolId: string, versionId: string, effectiveFrom: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/publish", {
      params: { path: { schoolId, versionId } },
      body: { effectiveFrom },
    }),
  );

export const createEntry = async (schoolId: string, versionId: string, body: EntryRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries", {
      params: { path: { schoolId, versionId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const replaceEntry = async (schoolId: string, versionId: string, entryId: string, body: EntryRequest) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/{entryId}", {
      params: { path: { schoolId, versionId, entryId } },
      body,
    }),
  );

export const deleteEntry = async (schoolId: string, versionId: string, entryId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/{entryId}", { params: { path: { schoolId, versionId, entryId } } }),
  );

/** What the lesson would clash with; writes nothing. */
export const checkEntry = async (schoolId: string, versionId: string, body: EntryCheckRequest) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/check", {
      params: { path: { schoolId, versionId } },
      body,
    }),
  );

export const createOverride = async (schoolId: string, body: OverrideRequest, key: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/timetable/overrides", { params: { path: { schoolId } }, headers: { "Idempotency-Key": key }, body }));

export const deleteOverride = async (schoolId: string, overrideId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/timetable/overrides/{overrideId}", { params: { path: { schoolId, overrideId } } }));

// --- the generator (M38) --------------------------------------------------------------------------------------

export const fetchGenerationJobs = async (schoolId: string, versionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/generation-jobs", { params: { path: { schoolId, versionId } } }));

/** Starts a run (an `Idempotency-Key`: the API marks this create idempotent). One run per school at a time. */
export const startGeneration = async (schoolId: string, versionId: string, body: GenerateRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/generate", {
      params: { path: { schoolId, versionId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const cancelGeneration = async (schoolId: string, jobId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/timetable/generation-jobs/{jobId}/cancel", { params: { path: { schoolId, jobId } } }));

/** Locks or unlocks a lesson of a DRAFT: the generator keeps a locked lesson where it is. */
export const setEntryLocked = async (schoolId: string, versionId: string, entryId: string, locked: boolean) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/timetable/versions/{versionId}/entries/{entryId}/locked", {
      params: { path: { schoolId, versionId, entryId } },
      body: { locked },
    }),
  );

export const fetchAvailability = async (schoolId: string, teacherId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/timetable/teacher-availability", { params: { path: { schoolId }, query: { teacherId } } }));

export const setAvailability = async (schoolId: string, teacherId: string, body: AvailabilityRequest) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/timetable/teacher-availability/{teacherId}", { params: { path: { schoolId, teacherId } }, body }));
