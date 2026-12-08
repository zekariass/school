import { MAX_FILES, MAX_SUBMISSION_TEXT, acceptsFiles, acceptsText } from "./view";
import type { Assignment, Submission, SubmissionType } from "./types";

/**
 * A hand-in is one user action. Starting an attempt is idempotent by `clientOpId`: when a call fails without an answer, the same
 * action retried must send the same id, so an attempt that did reach the API is never created twice; the API answers the
 * attempt that exists. A different hand-in, or the same one after it worked, gets a new id.
 */
export interface HandInIntent {
  assignmentId: string;
  /** Set when a guardian hands in for a child; empty for a student. */
  studentId: string;
  text: string;
  mediaIds: readonly string[];
  mode: "DRAFT" | "SUBMIT";
  /** The person's group in group work (an id, never a name). */
  groupId?: string;
}

export interface HandInBody {
  studentId?: string;
  clientOpId: string;
  textContent?: string;
  mediaIds: string[];
  mode: "DRAFT" | "SUBMIT";
  groupId?: string;
}

export function fingerprint(intent: HandInIntent): string {
  return JSON.stringify([intent.assignmentId, intent.studentId, intent.text.trim(), [...intent.mediaIds], intent.mode]);
}

export function toBody(intent: HandInIntent, clientOpId: string): HandInBody {
  const text = intent.text.trim();
  return {
    ...(intent.studentId ? { studentId: intent.studentId } : {}),
    clientOpId,
    ...(text ? { textContent: text } : {}),
    mediaIds: [...intent.mediaIds],
    mode: intent.mode,
    ...(intent.groupId ? { groupId: intent.groupId } : {}),
  };
}

export interface OpTracker {
  /** The body for this intent: the same `clientOpId` while the previous try of the same intent did not succeed. */
  begin(intent: HandInIntent): HandInBody;
  /** The hand-in went through: the next one starts a new operation. */
  succeeded(): void;
}

export function createOpTracker(newId: () => string): OpTracker {
  let pending: { print: string; id: string } | null = null;
  return {
    begin(intent) {
      const print = fingerprint(intent);
      if (!pending || pending.print !== print) pending = { print, id: newId() };
      return toBody(intent, pending.id);
    },
    succeeded() {
      pending = null;
    },
  };
}

export type HandInProblem = "empty" | "textTooLong" | "tooManyFiles" | "typeNotAccepted";

/** What is wrong with a hand-in before it is sent (an empty one, text where text is not asked for); the API checks again. */
export function handInProblems(
  assignment: Pick<Assignment, "submissionTypes">,
  state: { text: string; files: readonly unknown[] },
  forHandIn: boolean,
): HandInProblem[] {
  const out: HandInProblem[] = [];
  const text = state.text.trim();
  if (text && !acceptsText(assignment.submissionTypes)) out.push("typeNotAccepted");
  if (state.files.length > 0 && !acceptsFiles(assignment.submissionTypes)) out.push("typeNotAccepted");
  if (text.length > MAX_SUBMISSION_TEXT) out.push("textTooLong");
  if (state.files.length > MAX_FILES) out.push("tooManyFiles");
  if (forHandIn && !text && state.files.length === 0) out.push("empty");
  return out;
}

export interface HandInForm {
  text: string;
  files: { mediaId: string; kind: string }[];
}

export const emptyHandIn = (): HandInForm => ({ text: "", files: [] });

/** The editor's starting point: an open draft's own text and files. */
export function handInFromDraft(draft: Submission | undefined): HandInForm {
  return draft ? { text: draft.textContent ?? "", files: draft.files.map((f) => ({ mediaId: f.mediaId, kind: f.kind })) } : emptyHandIn();
}

/** Which kinds of file the hand-in field offers (photos, files or both), as message keys. */
export function fileFieldKind(types: readonly SubmissionType[]): "photo" | "file" | "both" | null {
  const photo = types.includes("PHOTO");
  const file = types.includes("FILE");
  return photo && file ? "both" : photo ? "photo" : file ? "file" : null;
}

/** The draft a form was filled from: its id and the version an edit of a group's shared work must name. */
export const pinDraft = (draft: Pick<Submission, "id" | "version" | "status"> | undefined): { id: string; version: number } | null =>
  draft && draft.status === "DRAFT" ? { id: draft.id, version: draft.version ?? 0 } : null;

/** Refusals that mean a teammate got there first: the person is offered the group's latest version. */
export const isStaleGroupWork = (code: string | undefined): boolean =>
  code === "assignments.submission_changed" || code === "assignments.attempt_in_progress";
