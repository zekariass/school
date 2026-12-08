import { instantToLocal, localToInstant } from "@/lib/feed/schedule";
import type { Assignment, AssignmentCreate, AssignmentType, AssignmentUpdate, SubmissionType } from "./types";
import { MAX_ATTEMPTS, MAX_FILES, MAX_INSTRUCTIONS, MAX_TARGETS, MAX_TITLE, MIN_ATTEMPTS } from "./view";

/**
 * The teacher's form. Dates are picked on the school's wall clock (`yyyy-MM-ddTHH:mm`) and sent as instants of that zone,
 * never the browser's. Only what can be wrong before sending is checked here (a missing title, a date that does not
 * exist); whether a due date is in the past, a subject belongs to the class or attempts may go down is the API's call.
 */
export interface AssignmentFormState {
  assignmentType: AssignmentType;
  title: string;
  instructions: string;
  subjectId: string;
  submissionTypes: SubmissionType[];
  /** `yyyy-MM-ddTHH:mm` on the school's clock; empty for no deadline. */
  dueLocal: string;
  allowLate: boolean;
  /** Empty for no limit on late work. */
  lateUntilLocal: string;
  maxAttempts: string;
  audience: "all" | "some";
  studentIds: string[];
  files: { mediaId: string; kind: string }[];
  /** One shared hand-in per group; fixed once published. */
  groupWork: boolean;
  /** New assignments only. */
  publish: "draft" | "now" | "later";
  publishLocal: string;
}

export function initialForm(): AssignmentFormState {
  return {
    assignmentType: "HOMEWORK",
    title: "",
    instructions: "",
    subjectId: "",
    submissionTypes: ["TEXT", "PHOTO", "FILE"],
    dueLocal: "",
    allowLate: true,
    lateUntilLocal: "",
    maxAttempts: "1",
    audience: "all",
    studentIds: [],
    files: [],
    groupWork: false,
    publish: "draft",
    publishLocal: "",
  };
}

export function formFromAssignment(a: Assignment, timeZone: string): AssignmentFormState {
  return {
    assignmentType: a.assignmentType,
    title: a.title,
    instructions: a.instructions ?? "",
    subjectId: a.subjectId ?? "",
    submissionTypes: [...a.submissionTypes],
    dueLocal: a.dueAt ? (instantToLocal(a.dueAt, timeZone) ?? "") : "",
    allowLate: a.allowLate ?? true,
    lateUntilLocal: a.lateUntil ? (instantToLocal(a.lateUntil, timeZone) ?? "") : "",
    maxAttempts: String(a.maxAttempts ?? 1),
    audience: a.assignedToAll ? "all" : "some",
    studentIds: [...(a.targetStudentIds ?? [])],
    files: a.files.map((f) => ({ mediaId: f.mediaId, kind: f.kind })),
    groupWork: a.groupWork ?? false,
    publish: "draft",
    publishLocal: a.publishAt ? (instantToLocal(a.publishAt, timeZone) ?? "") : "",
  };
}

export type FormProblem =
  | "titleRequired"
  | "titleTooLong"
  | "instructionsTooLong"
  | "typesRequired"
  | "dueInvalid"
  | "lateUntilInvalid"
  | "attemptsInvalid"
  | "studentsRequired"
  | "tooManyStudents"
  | "tooManyFiles"
  | "publishInvalid";

/** What is wrong before anything is sent; the API checks everything again. */
export function formProblems(state: AssignmentFormState, timeZone: string, creating: boolean): FormProblem[] {
  const out: FormProblem[] = [];
  const title = state.title.trim();
  if (!title) out.push("titleRequired");
  else if (title.length > MAX_TITLE) out.push("titleTooLong");
  if (state.instructions.trim().length > MAX_INSTRUCTIONS) out.push("instructionsTooLong");
  if (state.submissionTypes.length === 0) out.push("typesRequired");
  if (state.dueLocal && !localToInstant(state.dueLocal, timeZone)) out.push("dueInvalid");
  if (state.lateUntilLocal && !localToInstant(state.lateUntilLocal, timeZone)) out.push("lateUntilInvalid");
  const attempts = Number(state.maxAttempts);
  if (!Number.isInteger(attempts) || attempts < MIN_ATTEMPTS || attempts > MAX_ATTEMPTS) out.push("attemptsInvalid");
  if (state.audience === "some") {
    if (state.studentIds.length === 0) out.push("studentsRequired");
    if (state.studentIds.length > MAX_TARGETS) out.push("tooManyStudents");
  }
  if (state.files.length > MAX_FILES) out.push("tooManyFiles");
  if (creating && state.publish === "later" && !localToInstant(state.publishLocal, timeZone)) out.push("publishInvalid");
  return out;
}

const iso = (local: string, timeZone: string): string | undefined => localToInstant(local, timeZone)?.toISOString();

/** The create request. `publish: "later"` is PUBLISH with a `publishAt` in the future (the API makes it SCHEDULED). */
export function buildCreateBody(state: AssignmentFormState, classId: string, timeZone: string): AssignmentCreate {
  const instructions = state.instructions.trim();
  return {
    classId,
    assignmentType: state.assignmentType,
    title: state.title.trim(),
    ...(instructions ? { instructions } : {}),
    ...(state.subjectId ? { subjectId: state.subjectId } : {}),
    submissionTypes: orderedTypes(state.submissionTypes),
    ...(state.dueLocal ? { dueAt: iso(state.dueLocal, timeZone) } : {}),
    allowLate: state.allowLate,
    ...(state.allowLate && state.lateUntilLocal ? { lateUntil: iso(state.lateUntilLocal, timeZone) } : {}),
    maxAttempts: Number(state.maxAttempts),
    ...(state.audience === "some" ? { targetStudentIds: [...state.studentIds] } : {}),
    mediaIds: state.files.map((f) => f.mediaId),
    ...(state.groupWork ? { groupWork: true } : {}),
    mode: state.publish === "draft" ? "DRAFT" : "PUBLISH",
    ...(state.publish === "later" ? { publishAt: iso(state.publishLocal, timeZone) } : {}),
  };
}

const sameSet = (a: readonly string[], b: readonly string[]) => a.length === b.length && [...a].sort().join() === [...b].sort().join();
const orderedTypes = (types: readonly SubmissionType[]): SubmissionType[] => (["TEXT", "PHOTO", "FILE"] as const).filter((t) => types.includes(t));

/**
 * The edit: only what changed (a missing field is "unchanged" for the API, and a published assignment refuses a change of
 * type, subject, submission types or audience, so those are sent only when the person changed them). Clearing a date sends
 * its `clear…` flag.
 */
export function buildUpdateBody(state: AssignmentFormState, original: Assignment, timeZone: string): AssignmentUpdate {
  const body: AssignmentUpdate = {};
  const title = state.title.trim();
  if (title !== original.title) body.title = title;
  const instructions = state.instructions.trim();
  if (instructions !== (original.instructions ?? "")) body.instructions = instructions;
  if (state.assignmentType !== original.assignmentType) body.assignmentType = state.assignmentType;
  if (state.subjectId && state.subjectId !== (original.subjectId ?? "")) body.subjectId = state.subjectId;
  if (!sameSet(state.submissionTypes, original.submissionTypes)) body.submissionTypes = orderedTypes(state.submissionTypes);

  const originalDue = original.dueAt ? (instantToLocal(original.dueAt, timeZone) ?? "") : "";
  if (state.dueLocal !== originalDue) {
    if (state.dueLocal) body.dueAt = iso(state.dueLocal, timeZone);
    else body.clearDueAt = true;
  }
  if (state.allowLate !== (original.allowLate ?? true)) body.allowLate = state.allowLate;
  const originalLate = original.lateUntil ? (instantToLocal(original.lateUntil, timeZone) ?? "") : "";
  const lateUntil = state.allowLate ? state.lateUntilLocal : "";
  if (lateUntil !== originalLate) {
    if (lateUntil) body.lateUntil = iso(lateUntil, timeZone);
    else body.clearLateUntil = true;
  }
  const attempts = Number(state.maxAttempts);
  if (attempts !== (original.maxAttempts ?? 1)) body.maxAttempts = attempts;

  if (state.audience === "all") {
    if (!original.assignedToAll) body.assignToAll = true;
  } else if (original.assignedToAll || !sameSet(state.studentIds, original.targetStudentIds ?? [])) {
    body.targetStudentIds = [...state.studentIds];
  }
  if (state.groupWork !== (original.groupWork ?? false)) body.groupWork = state.groupWork;
  if (!sameSet(state.files.map((f) => f.mediaId), original.files.map((f) => f.mediaId))) body.mediaIds = state.files.map((f) => f.mediaId);
  return body;
}

export const hasChanges = (body: AssignmentUpdate): boolean => Object.keys(body).length > 0;

/**
 * The key identifying one logical create: the same body keeps its `Idempotency-Key` while it is retried after a network
 * failure; a changed body gets a new one.
 */
export function submissionFingerprint(body: unknown): string {
  return JSON.stringify(body);
}
