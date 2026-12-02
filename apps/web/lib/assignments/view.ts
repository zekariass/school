import { ApiRequestError } from "@/lib/api-error";
import type { Assignment, AssignmentFile, AssignmentStatus, AssignmentType, RosterEntry, StudentAssignmentEntry, Submission, SubmissionStatus, SubmissionType } from "./types";

/** Pure helpers for what the assignment screens show. Nothing here decides who may do what: that is the API's. */

export const ASSIGNMENT_TYPES: readonly AssignmentType[] = ["HOMEWORK", "CLASSWORK", "PROJECT", "REVISION", "OTHER"];
export const SUBMISSION_TYPES: readonly SubmissionType[] = ["TEXT", "PHOTO", "FILE"];
export const MAX_TITLE = 200;
export const MAX_INSTRUCTIONS = 8000;
export const MAX_FEEDBACK = 8000;
export const MAX_SUBMISSION_TEXT = 20000;
export const MAX_FILES = 10;
export const MAX_TARGETS = 500;
/** The API accepts 1 to 10 attempts. */
export const MIN_ATTEMPTS = 1;
export const MAX_ATTEMPTS = 10;

const IMAGE_TYPES = ["image/jpeg", "image/png", "image/webp"];
const PDF = "application/pdf";

// --- files -------------------------------------------------------------------------------------

/** The file types a hand-in may carry: photos are images, a file is a PDF (the API checks again). */
export function submissionMimeTypes(types: readonly SubmissionType[]): string[] {
  return [...(types.includes("PHOTO") ? IMAGE_TYPES : []), ...(types.includes("FILE") ? [PDF] : [])];
}

/** The teacher's attachments: pictures and PDFs. */
export const ATTACHMENT_MIME_TYPES: readonly string[] = [...IMAGE_TYPES, PDF];

export const acceptsText = (types: readonly SubmissionType[]): boolean => types.includes("TEXT");
export const acceptsFiles = (types: readonly SubmissionType[]): boolean => types.includes("PHOTO") || types.includes("FILE");

export const imageFiles = (files: readonly AssignmentFile[]): AssignmentFile[] => files.filter((f) => f.kind === "IMAGE");
export const documentFiles = (files: readonly AssignmentFile[]): AssignmentFile[] => files.filter((f) => f.kind !== "IMAGE");

// --- what a student sees -----------------------------------------------------------------------

/** The columns of "My work": what to do, what waits for the teacher, what is settled. */
export type WorkGroup = "todo" | "waiting" | "done";

export const WORK_GROUPS: readonly WorkGroup[] = ["todo", "waiting", "done"];

/** Where an assignment sits in a student's list. A draft or a requested change is still "to do". */
export function workGroup(entry: Pick<StudentAssignmentEntry, "latest">): WorkGroup {
  switch (entry.latest?.status) {
    case "SUBMITTED":
      return "waiting";
    case "RETURNED":
    case "EXCUSED":
    case "MISSING":
      return "done";
    default:
      return "todo";
  }
}

/** The message key (under `…state.`) that names the state of the student's latest attempt. */
export function attemptStateKey(latest: Pick<Submission, "status"> | undefined): "notStarted" | SubmissionStatus {
  if (!latest) return "notStarted";
  return latest.status;
}

export type DueState = "none" | "overdue" | "soon" | "later";

const DAY_MS = 86_400_000;

/** How near the deadline is, for the badge only (late work is the API's decision, `acceptingSubmissions`). */
export function dueState(dueAt: string | undefined | null, now: Date): DueState {
  if (!dueAt) return "none";
  const due = new Date(dueAt).getTime();
  if (Number.isNaN(due)) return "none";
  if (due < now.getTime()) return "overdue";
  return due - now.getTime() <= DAY_MS ? "soon" : "later";
}

/** Entries of a student's list in one group. */
export const inGroup = (entries: readonly StudentAssignmentEntry[], group: WorkGroup): StudentAssignmentEntry[] => entries.filter((e) => workGroup(e) === group);

/**
 * The last attempt of a list oldest first: what the page shows at the top. A resubmission can be started when the API says the
 * assignment takes work and the last attempt is the teacher's request for one (or there is none yet).
 */
export function latestAttempt(attempts: readonly Submission[]): Submission | undefined {
  return attempts.length > 0 ? attempts[attempts.length - 1] : undefined;
}

/** An open draft the person may edit: the API says so on the attempt itself. */
export function editableDraft(attempts: readonly Submission[]): Submission | undefined {
  const last = latestAttempt(attempts);
  return last && last.status === "DRAFT" && last.capabilities.canEdit ? last : undefined;
}

/**
 * Whether the page offers "start" (a new attempt): the API's `canSubmit` on the assignment (addressed and accepting work)
 * and no attempt that is already open, handed in or settled. A first attempt, or the one after a requested resubmission; the
 * API still answers 409 for anything else (attempts used up, marked by the teacher) and the page shows its sentence.
 */
export function mayStartAttempt(assignment: Pick<Assignment, "capabilities">, attempts: readonly Submission[]): boolean {
  if (!assignment.capabilities.canSubmit) return false;
  const last = latestAttempt(attempts);
  return !last || last.status === "RESUBMIT_REQUESTED";
}

/** The most recent teacher words for the person: the feedback of the newest attempt that has some. */
export function latestFeedback(attempts: readonly Submission[]): Submission | undefined {
  for (let i = attempts.length - 1; i >= 0; i--) {
    if (attempts[i]!.feedback) return attempts[i];
  }
  return undefined;
}

// --- what a teacher sees -----------------------------------------------------------------------

export type RosterState = "NOT_STARTED" | SubmissionStatus;

export function rosterState(entry: Pick<RosterEntry, "state">): RosterState {
  return entry.state as RosterState;
}

export interface RosterSummary {
  total: number;
  handedIn: number;
  toReview: number;
  returned: number;
  notStarted: number;
  excusedOrMissing: number;
  resubmit: number;
}

/** The numbers over the top of a roster: how many handed in, how many wait for the teacher. */
export function summarizeRoster(entries: readonly Pick<RosterEntry, "state">[]): RosterSummary {
  const out: RosterSummary = { total: entries.length, handedIn: 0, toReview: 0, returned: 0, notStarted: 0, excusedOrMissing: 0, resubmit: 0 };
  for (const entry of entries) {
    switch (rosterState(entry)) {
      case "SUBMITTED":
        out.toReview++;
        out.handedIn++;
        break;
      case "RETURNED":
        out.returned++;
        out.handedIn++;
        break;
      case "RESUBMIT_REQUESTED":
        out.resubmit++;
        out.handedIn++;
        break;
      case "EXCUSED":
      case "MISSING":
        out.excusedOrMissing++;
        break;
      case "NOT_STARTED":
        out.notStarted++;
        break;
      default:
        break;
    }
  }
  return out;
}

/** All roster entries of the loaded pages, a student once, in the order first seen. */
export function mergeRoster(pages: readonly { items: RosterEntry[] }[] | undefined): RosterEntry[] {
  const seen = new Set<string>();
  const out: RosterEntry[] = [];
  for (const page of pages ?? []) {
    for (const entry of page.items) {
      if (seen.has(entry.studentId)) continue;
      seen.add(entry.studentId);
      out.push(entry);
    }
  }
  return out;
}

/** What a teacher can do with a roster row: from the attempt's own flags, never from a role. */
export function rosterActions(entry: RosterEntry): { review: boolean; mark: boolean; unmark: boolean } {
  const caps = entry.latest?.capabilities;
  const state = rosterState(entry);
  return {
    review: !!caps?.canReview && state === "SUBMITTED",
    // A student with no attempt can be marked; a mark can be taken back (the API refuses what is not allowed).
    mark: state === "NOT_STARTED" || (!!caps?.canMark && state !== "EXCUSED" && state !== "MISSING"),
    unmark: state === "EXCUSED" || state === "MISSING",
  };
}

/** Controls of the assignment page from its own capabilities. */
export function assignmentActions(a: Pick<Assignment, "status" | "capabilities">): {
  edit: boolean;
  publish: boolean;
  close: boolean;
  reopen: boolean;
  archive: boolean;
  remove: boolean;
  review: boolean;
} {
  const c = a.capabilities;
  return {
    edit: !!c.canEdit,
    publish: !!c.canPublish,
    close: !!c.canClose,
    // There is no `canReopen`: a CLOSED assignment can be reopened by whoever may archive it (the API answers 409 otherwise).
    reopen: a.status === "CLOSED" && !!c.canArchive,
    archive: !!c.canArchive,
    remove: !!c.canDelete,
    review: !!c.canReview,
  };
}

export function statusTone(status: AssignmentStatus): "neutral" | "info" | "success" | "warning" {
  switch (status) {
    case "PUBLISHED":
      return "success";
    case "SCHEDULED":
      return "info";
    case "CLOSED":
      return "warning";
    default:
      return "neutral";
  }
}

/**
 * Whether to offer "New assignment" on a class page. The list answer has no create flag, so this follows the API's rule for
 * who sets work (the class's LEAD, CO_TEACHER or SUBJECT_TEACHER); the API still decides (403 `assignments.not_allowed` is
 * shown as its own sentence).
 */
export function offersNewAssignment(c: { myMembership?: string | null; myTeacherRole?: string | null }): boolean {
  return c.myMembership === "TEACHER" && (c.myTeacherRole === "LEAD" || c.myTeacherRole === "CO_TEACHER" || c.myTeacherRole === "SUBJECT_TEACHER");
}

// --- text helpers ------------------------------------------------------------------------------

/** A description kept per language: the viewer's language, else English, else the first one the API sent. */
export function localizedText(map: Readonly<Record<string, string>> | undefined, locale: string): string {
  if (!map) return "";
  return map[locale] ?? map.en ?? Object.values(map)[0] ?? "";
}

/** True when the API answered that the school has not turned assignments on (403 `assignments.feature_disabled`). */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === "assignments.feature_disabled";
}

/** True for a 404 (the page says "nothing here" without saying why). */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 404;
}
