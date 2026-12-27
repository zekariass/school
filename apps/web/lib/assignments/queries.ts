import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type {
  AssignmentCreate,
  AssignmentStatus,
  AssignmentUpdate,
  GradebookLinkRequest,
  ExtensionBody,
  GroupMarkBody,
  MarkStatus,
  ReviewAction,
} from "./types";

type S = components["schemas"];

/** Page size of the lists ("Load more"). */
export const ASSIGNMENTS_PAGE = 12;
const ROSTER_PAGE = 50;

/**
 * Assignments are children's work (titles, instructions, hand-ins, feedback, names): they live in TanStack memory only
 * and only briefly after the screen that used them is gone (three minutes), never in storage, a URL, a title or a log.
 */
export const ASSIGNMENTS_GC_MS = 3 * 60_000;

const api = () => getBrowserApi();

/** Query keys. Everything under one root (`assignments`), in memory only. */
export const ak = {
  all: ["assignments"] as const,
  classList: (schoolId: string, classId: string, status: string) => ["assignments", schoolId, "class", classId, status] as const,
  /** One assignment of the school (the key does not say who is looking). */
  one: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId] as const,
  studentList: (schoolId: string, studentId: string) => ["assignments", schoolId, "student", studentId] as const,
  /** The one-item read the navigation uses to learn whether the school has assignments on. */
  probe: (schoolId: string, studentId: string) => ["assignments", schoolId, "probe", studentId] as const,
  attempts: (schoolId: string, assignmentId: string, studentId: string) => ["assignments", schoolId, "one", assignmentId, "attempts", studentId] as const,
  roster: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "roster"] as const,
  objectives: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "objectives"] as const,
  objectiveSearch: (schoolId: string, text: string) => ["assignments", schoolId, "objective-search", text] as const,
  subjects: (schoolId: string) => ["assignments", schoolId, "subjects"] as const,
  gradebook: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "gradebook"] as const,
  linkCandidates: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "link-candidates"] as const,
  scores: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "scores"] as const,
  groups: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "groups"] as const,
  extensions: (schoolId: string, assignmentId: string) => ["assignments", schoolId, "one", assignmentId, "extensions"] as const,
};

// --- reads -------------------------------------------------------------------------------------

export const fetchClassAssignments = async (schoolId: string, classId: string, status?: AssignmentStatus, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/assignments", {
      params: { path: { schoolId, classId }, query: { status, cursor, limit: ASSIGNMENTS_PAGE } },
    }),
  );

export const fetchStudentAssignments = async (schoolId: string, studentId: string, status?: AssignmentStatus, cursor?: string, limit = ASSIGNMENTS_PAGE) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/students/{studentId}/assignments", {
      params: { path: { schoolId, studentId }, query: { status, cursor, limit } },
    }),
  );

/** A machine translation of a published (or closed) assignment's title and instructions; never of anybody's work. */
export const translateAssignment = async (schoolId: string, assignmentId: string, language: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/translation", {
      params: { path: { schoolId, assignmentId }, query: { language } },
    }),
  );

export const fetchAssignment = async (schoolId: string, assignmentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}", { params: { path: { schoolId, assignmentId } } }));

/** The attempts of one student, oldest first, as far as the caller may read them. */
export const fetchAttempts = async (schoolId: string, assignmentId: string, studentId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}/students/{studentId}/submissions", {
      params: { path: { schoolId, assignmentId, studentId } },
    }),
  );

export const fetchRoster = async (schoolId: string, assignmentId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions", {
      params: { path: { schoolId, assignmentId }, query: { cursor, limit: ROSTER_PAGE } },
    }),
  );

export const fetchObjectives = async (schoolId: string, assignmentId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}/objectives", { params: { path: { schoolId, assignmentId } } }),
  );

export const searchObjectives = async (schoolId: string, q: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/curriculum/objectives/search", { params: { path: { schoolId }, query: { q, limit: 20 } } }));

// --- teacher writes ----------------------------------------------------------------------------

/** Creating carries an `Idempotency-Key` (the same while the same form is retried). */
export const createAssignment = async (schoolId: string, body: AssignmentCreate, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateAssignment = async (schoolId: string, assignmentId: string, body: AssignmentUpdate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/assignments/{assignmentId}", { params: { path: { schoolId, assignmentId } }, body }));

export const publishAssignment = async (schoolId: string, assignmentId: string, publishAt?: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/publish", {
      params: { path: { schoolId, assignmentId } },
      body: publishAt ? { publishAt } : {},
    }),
  );

export type StatusMove = "close" | "reopen" | "archive";

export const moveAssignment = async (schoolId: string, assignmentId: string, move: StatusMove) => {
  const path = { params: { path: { schoolId, assignmentId } } };
  const result =
    move === "close"
      ? await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/close", path)
      : move === "reopen"
        ? await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/reopen", path)
        : await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/archive", path);
  return unwrap(result);
};

export const deleteAssignment = async (schoolId: string, assignmentId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/assignments/{assignmentId}", { params: { path: { schoolId, assignmentId } } }));

export const reviewSubmission = async (schoolId: string, assignmentId: string, submissionId: string, action: ReviewAction, feedback?: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions/{submissionId}/review", {
      params: { path: { schoolId, assignmentId, submissionId } },
      body: { action, feedback },
    }),
  );

export const markStudent = async (schoolId: string, assignmentId: string, studentId: string, status: MarkStatus) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/assignments/{assignmentId}/students/{studentId}/mark", {
      params: { path: { schoolId, assignmentId, studentId } },
      body: { status },
    }),
  );

export const unmarkStudent = async (schoolId: string, assignmentId: string, studentId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/assignments/{assignmentId}/students/{studentId}/mark", {
      params: { path: { schoolId, assignmentId, studentId } },
    }),
  );

export const replaceObjectives = async (schoolId: string, assignmentId: string, objectiveIds: string[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/assignments/{assignmentId}/objectives", {
      params: { path: { schoolId, assignmentId } },
      body: { objectiveIds },
    }),
  );

// --- gradebook --------------------------------------------------------------------------------

export const fetchGradebookLink = async (schoolId: string, assignmentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}/gradebook", { params: { path: { schoolId, assignmentId } } }));

export const putGradebookLink = async (schoolId: string, assignmentId: string, body: GradebookLinkRequest) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/assignments/{assignmentId}/gradebook", { params: { path: { schoolId, assignmentId } }, body }));

export const deleteGradebookLink = async (schoolId: string, assignmentId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/assignments/{assignmentId}/gradebook", { params: { path: { schoolId, assignmentId } } }));

// --- hand-in -----------------------------------------------------------------------------------

export type SubmissionStart = S["SubmissionRequest"];

/** Starts an attempt. Idempotent by `clientOpId`: NO `Idempotency-Key` header (the API forbids it). */
export const startSubmission = async (schoolId: string, assignmentId: string, body: SubmissionStart) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions", {
      params: { path: { schoolId, assignmentId } },
      body,
    }),
  );

export const editSubmission = async (schoolId: string, assignmentId: string, submissionId: string, body: S["SubmissionUpdateRequest"]) =>
  unwrap(
    await api().PATCH("/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions/{submissionId}", {
      params: { path: { schoolId, assignmentId, submissionId } },
      body,
    }),
  );

export const handInSubmission = async (schoolId: string, assignmentId: string, submissionId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/submissions/{submissionId}/submit", {
      params: { path: { schoolId, assignmentId, submissionId } },
    }),
  );

// --- group work --------------------------------------------------------------------------------

/** The groups as the caller may read them: every group (reviewers), their own (a student), their child's (a guardian). */
export const fetchGroups = async (schoolId: string, assignmentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups", { params: { path: { schoolId, assignmentId } } }));

/** Forming a group carries an `Idempotency-Key` (the same while the same group is retried). */
export const createGroup = async (schoolId: string, assignmentId: string, body: S["AssignmentGroupRequest"], key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups", {
      params: { path: { schoolId, assignmentId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateGroup = async (schoolId: string, assignmentId: string, groupId: string, body: S["AssignmentGroupUpdateRequest"]) =>
  unwrap(
    await api().PATCH("/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups/{groupId}", {
      params: { path: { schoolId, assignmentId, groupId } },
      body,
    }),
  );

export const deleteGroup = async (schoolId: string, assignmentId: string, groupId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups/{groupId}", {
      params: { path: { schoolId, assignmentId, groupId } },
    }),
  );

export const putGroupMark = async (schoolId: string, assignmentId: string, groupId: string, body: GroupMarkBody) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups/{groupId}/mark", {
      params: { path: { schoolId, assignmentId, groupId } },
      body,
    }),
  );

export const deleteGroupMark = async (schoolId: string, assignmentId: string, groupId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/assignments/{assignmentId}/groups/{groupId}/mark", {
      params: { path: { schoolId, assignmentId, groupId } },
    }),
  );

// --- individual deadlines ----------------------------------------------------------------------

export const fetchExtensions = async (schoolId: string, assignmentId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/assignments/{assignmentId}/extensions", {
      params: { path: { schoolId, assignmentId }, query: { cursor, limit: ROSTER_PAGE } },
    }),
  );

export const putExtension = async (schoolId: string, assignmentId: string, body: ExtensionBody) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/assignments/{assignmentId}/extensions", { params: { path: { schoolId, assignmentId } }, body }));

export const deleteExtension = async (schoolId: string, assignmentId: string, extensionId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/assignments/{assignmentId}/extensions/{extensionId}", {
      params: { path: { schoolId, assignmentId, extensionId } },
    }),
  );
