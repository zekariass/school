/**
 * Pure rules of the tutor inquiry screens (M27c). What may be shown is the API's answer: the capabilities, an inquiry's
 * `canPost`/`canClose`/`canBlock`, its `status`, a 404. Nothing here decides who may contact whom, which limit applies or
 * what a message may contain: the API does, and its refusals are shown in its own words. The functions below only choose
 * which control is drawn, build requests and keep a retry the same request.
 */
import { ApiRequestError } from "@/lib/api-error";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { displayText } from "@/lib/messaging/text";
import type { DirectoryProfile } from "@/lib/tutor-directory/types";
import { AGE_BANDS, type AgeBand, type InquiryCapabilities, type InquiryMessage, type InquiryMessagePage, type InquirerRole, type InquirySummary, type InquiryView, type StartRequest } from "./types";

// ---- who sees what -------------------------------------------------------------------------------------------------

export type InquiryGate = "loading" | "hidden" | "error" | "closed" | "open";

/**
 * What the inbox shows. A 404 (a child's account, a country where the directory is off) looks like a page that does not
 * exist; a person who is neither a verified adult nor a tutor gets one sentence; a failed refresh keeps the last answer
 * (the API checks every read again), a 404 never does.
 */
export function inquiryGate(capabilities: InquiryCapabilities | undefined, error?: unknown): InquiryGate {
  if (error instanceof ApiRequestError && error.status === 404) return "hidden";
  if (!capabilities) return error ? "error" : "loading";
  return capabilities.mayInquire || capabilities.isTutor ? "open" : "closed";
}

/** Whether a link to the inbox is offered anywhere: only when the API says this person has a side in it. */
export function showsInquiryEntry(capabilities: InquiryCapabilities | undefined): boolean {
  return capabilities?.mayInquire === true || capabilities?.isTutor === true;
}

/** Which inbox lists the API serves to this person: the adult's own, the tutor's, or both. */
export function inboxSides(capabilities: InquiryCapabilities | undefined): ("INQUIRER" | "TUTOR")[] {
  if (!capabilities) return [];
  const sides: ("INQUIRER" | "TUTOR")[] = [];
  if (capabilities.mayInquire) sides.push("INQUIRER");
  if (capabilities.isTutor) sides.push("TUTOR");
  return sides;
}

/**
 * "Contact this tutor" is drawn on a profile only when the API says this person may start an inquiry and the listing
 * itself says the tutor is taking learners. The API decides again at the first message.
 */
export function showsContact(capabilities: InquiryCapabilities | undefined, profile: Pick<DirectoryProfile, "settings"> | undefined): boolean {
  if (!capabilities?.mayInquire || capabilities.isTutor) return false;
  return profile?.settings?.acceptingLearners !== false;
}

/** The "not taking new learners" sentence replaces the button when the listing says so (the tutor's own, public choice). */
export function pausedListing(capabilities: InquiryCapabilities | undefined, profile: Pick<DirectoryProfile, "settings"> | undefined): boolean {
  return capabilities?.mayInquire === true && !capabilities.isTutor && profile?.settings?.acceptingLearners === false;
}

// ---- the first message ---------------------------------------------------------------------------------------------

export interface StartDraft {
  role: InquirerRole;
  /** Empty until chosen (a parent picks the child's age band; a learner's is ADULT). */
  ageBand: AgeBand | "";
  /** One of the tutor's listed subjects, or empty. */
  subject: string;
  body: string;
  /** The version of the family notice the person ticked as read: it counts only while it is the version in force. */
  noticeSeenVersionId: string | null;
  /** The id of this request: kept for a retry of the same content, renewed when the content changed. */
  requestId: string;
  /** The content of the last attempt under `requestId` (null before any). */
  attempt: string | null;
}

export function newStartDraft(id: () => string = newIdempotencyKey): StartDraft {
  return { role: "PARENT", ageBand: "", subject: "", body: "", noticeSeenVersionId: null, requestId: id(), attempt: null };
}

/** The age bands offered for a role, out of those the API listed: a parent asks for a child, a learner is an adult. */
export function ageBandsFor(role: InquirerRole, listed: readonly AgeBand[] | undefined): AgeBand[] {
  const known = AGE_BANDS.filter((band) => (listed ?? AGE_BANDS).includes(band));
  return role === "LEARNER" ? known.filter((band) => band === "ADULT") : known.filter((band) => band !== "ADULT");
}

/** Changing the role changes the age bands offered: a band that is no longer offered is cleared, a learner's is ADULT. */
export function withRole(draft: StartDraft, role: InquirerRole, listed: readonly AgeBand[] | undefined): StartDraft {
  const offered = ageBandsFor(role, listed);
  const ageBand = draft.ageBand && offered.includes(draft.ageBand) ? draft.ageBand : role === "LEARNER" ? (offered[0] ?? "") : "";
  return { ...draft, role, ageBand };
}

/** The subjects of the tutor's own listing, each once, in the order the listing has them. */
export function subjectChoices(profile: Pick<DirectoryProfile, "subjects"> | undefined): string[] {
  const names = (profile?.subjects ?? []).map((subject) => subject.name?.trim() ?? "").filter(Boolean);
  return [...new Set(names)];
}

export type StartProblem = "ageBand" | "empty" | "tooLong" | "noticeUnseen" | "noNotice";

/** Characters as people count them (code points). */
export function charCount(text: string): number {
  return Array.from(text).length;
}

/** Characters left under the first message (negative when over): the limit is the API's (`firstMessageMaxChars`). */
export function charsLeft(text: string, max: number): number {
  return max - charCount(text.trim());
}

function fingerprintOf(draft: StartDraft): string {
  return JSON.stringify([draft.role, draft.ageBand, draft.subject, draft.body.trim(), draft.noticeSeenVersionId]);
}

export type StartCheck = { ok: true; request: StartRequest; draft: StartDraft } | { ok: false; problem: StartProblem };

/**
 * Checks the form (only what the person can fix before sending) and builds the request. The family notice's version is the
 * one the API sent with the capabilities: without it nothing can be sent. The request id stays the same while the same
 * content is retried and is renewed when anything changed since the last attempt.
 */
export function checkStart(draft: StartDraft, tutorId: string, capabilities: InquiryCapabilities | undefined, id: () => string = newIdempotencyKey): StartCheck {
  const notice = capabilities?.familyNotice;
  if (!notice) return { ok: false, problem: "noNotice" };
  if (draft.noticeSeenVersionId !== notice.versionId) return { ok: false, problem: "noticeUnseen" };
  if (!draft.ageBand) return { ok: false, problem: "ageBand" };
  const body = draft.body.trim();
  if (body.length === 0) return { ok: false, problem: "empty" };
  if (charCount(body) > (capabilities?.firstMessageMaxChars ?? 0)) return { ok: false, problem: "tooLong" };
  const print = fingerprintOf(draft);
  const requestId = draft.attempt !== null && draft.attempt !== print ? id() : draft.requestId;
  return {
    ok: true,
    draft: { ...draft, requestId, attempt: print },
    request: {
      tutorId,
      inquirerRole: draft.role,
      ageBand: draft.ageBand,
      body,
      clientRequestId: requestId,
      familyNoticeVersionId: notice.versionId,
      ...(draft.subject ? { subjectName: draft.subject } : {}),
    },
  };
}

// ---- a conversation ------------------------------------------------------------------------------------------------

export type InquiryState = "open" | "readOnly" | "closed";

/**
 * Open (writing allowed), read-only (open, but the API says the caller may not post now: for example while the tutor's
 * listing is not live; the reason is never shown) or closed. `canPost` is the API's.
 */
export function inquiryState(view: Pick<InquiryView, "canPost" | "summary">): InquiryState {
  const status = view.summary.status;
  if (status === "CLOSED" || status === "BLOCKED") return "closed";
  return view.canPost ? "open" : "readOnly";
}

export type ClosedNote = "closedByYou" | "blockedByYou" | "closedInactive" | "closed";

/**
 * What a closed conversation says. Only what the person did themselves is named; everything else is "closed": the person who was
 * blocked, and a tutor whose listing was suspended, are told nothing more than that.
 */
export function closedNote(summary: Pick<InquirySummary, "closedReason" | "myRole">): ClosedNote {
  if (summary.closedReason === "BLOCKED") return "blockedByYou";
  if (summary.closedReason === summary.myRole) return "closedByYou";
  if (summary.closedReason === "INACTIVE") return "closedInactive";
  return "closed";
}

export type CounterpartLabel = { kind: "tutor"; name: string } | { kind: "role"; role: "PARENT" | "LEARNER" };

/** The family sees the tutor's public name; the tutor sees a role label only (never a name: the API sends none). */
export function counterpartLabel(summary: Pick<InquirySummary, "counterpart" | "inquirerRole" | "myRole">): CounterpartLabel {
  if (summary.myRole === "TUTOR") return { kind: "role", role: summary.counterpart.role === "LEARNER" || summary.inquirerRole === "LEARNER" ? "LEARNER" : "PARENT" };
  return { kind: "tutor", name: summary.counterpart.displayName?.trim() ?? "" };
}

/** The messages oldest first (the API pages newest first), each once. */
export function orderedMessages(pages: readonly InquiryMessagePage[] | undefined): InquiryMessage[] {
  const seen = new Set<string>();
  const out: InquiryMessage[] = [];
  for (const page of [...(pages ?? [])].reverse()) {
    for (const message of [...page.items].reverse()) {
      if (seen.has(message.id)) continue;
      seen.add(message.id);
      out.push(message);
    }
  }
  return out;
}

/** The text of a message as shown: plain text, never a link and never markup. A hidden message has no text. */
export function messageText(message: Pick<InquiryMessage, "body" | "status">): string | null {
  if (message.status === "HIDDEN" || message.body === undefined || message.body === null) return null;
  return displayText(message.body);
}

/** Whether a policy text is a draft: the version label the API sent says so. */
export function isDraftNotice(notice: { versionLabel: string } | undefined): boolean {
  return /draft/i.test(notice?.versionLabel ?? "");
}

// ---- writing a later message ---------------------------------------------------------------------------------------

export interface SendDraft {
  text: string;
  clientMessageId: string;
  /** The content of the last attempt under `clientMessageId`. */
  attempt: string | null;
}

export function newSendDraft(id: () => string = newIdempotencyKey): SendDraft {
  return { text: "", clientMessageId: id(), attempt: null };
}

export type SendProblem = "empty" | "tooLong";

/** The API's limit for a later message is 2,000 characters (messaging rules R8); the form only keeps the button off. */
export const MESSAGE_MAX = 2000;

export function sendProblem(text: string, max: number = MESSAGE_MAX): SendProblem | null {
  const body = text.trim();
  if (body.length === 0) return "empty";
  return charCount(body) > max ? "tooLong" : null;
}

/**
 * The request of a send and the draft to keep while it is in flight. The id stays when it is the same message as the last
 * attempt (a request that did arrive is never stored twice) and is renewed when the text changed since.
 */
export function prepareSend(draft: SendDraft, id: () => string = newIdempotencyKey): { request: { body: string; clientMessageId: string }; draft: SendDraft } {
  const body = draft.text.trim();
  const clientMessageId = draft.attempt !== null && draft.attempt !== body ? id() : draft.clientMessageId;
  return { request: { body, clientMessageId }, draft: { ...draft, clientMessageId, attempt: body } };
}

export function afterSent(id: () => string = newIdempotencyKey): SendDraft {
  return newSendDraft(id);
}

// ---- the platform moderator's case-bound read -----------------------------------------------------------------------

export const CASE_REASON_MIN = 10;
export const CASE_REASON_MAX = 300;

export type CaseReasonCheck = { ok: true; reason: string } | { ok: false; problem: "short" | "long" };

/** The reason is stored in the audit log: it keeps the button off until it can pass (the API checks again). */
export function checkCaseReason(input: string): CaseReasonCheck {
  const reason = input.trim();
  const length = charCount(reason);
  if (length < CASE_REASON_MIN) return { ok: false, problem: "short" };
  if (length > CASE_REASON_MAX) return { ok: false, problem: "long" };
  return { ok: true, reason };
}

/** The raw sign of a 429 for the API's own wait. */
export function waitOf(error: unknown): number | undefined {
  return error instanceof ApiRequestError && error.status === 429 ? error.retryAfter : undefined;
}
