import { ApiRequestError } from '@/lib/api-error';
import { cleanDetails } from '@/lib/moderation/report';

import type { AgeBand, InquiryCapabilities, InquirerRole, InquiryNotice, InquirySummary, InquiryView, StartRequest } from './types';

/**
 * Pure rules of the tutor inquiries on the phone. They only arrange what the API said (capabilities, `canPost`, `canClose`,
 * `canBlock`, the notices, the status); none of them decides whether somebody may contact a tutor, and the API checks every call
 * again. Nothing here reads a name, a child or a subject out of anything but what the API sent for display.
 */

/** A published text the API marks as a draft (its version label says so, like the web): both screens say so under the notice. */
export function isDraftNotice(notice: Pick<InquiryNotice, 'versionLabel'> | undefined): boolean {
  return !!notice && /draft/i.test(notice.versionLabel);
}

// --- who may start -----------------------------------------------------------------------------------------------------------

/** The form is offered only when the API says the caller may inquire and sent the notice to show (its version goes with the request). */
export function mayStart(capabilities: InquiryCapabilities | undefined): capabilities is InquiryCapabilities & { familyNotice: InquiryNotice } {
  return !!capabilities && capabilities.mayInquire && !capabilities.isTutor && !!capabilities.familyNotice;
}

/** Whether the entry to the inquiry list is offered: a person who may start one, or who is a tutor (who can only reply). */
export function showsInquiryEntry(capabilities: InquiryCapabilities | undefined): boolean {
  return !!capabilities && (capabilities.mayInquire || capabilities.isTutor);
}

// --- the start form ----------------------------------------------------------------------------------------------------------

export interface StartDraft {
  /** For a child (the tutor sees "Parent") or for oneself (the tutor sees "Learner"). */
  role: InquirerRole | null;
  ageBand: AgeBand | null;
  /** One of the tutor's own listed subjects, or empty for "not sure yet". Never free text. */
  subject: string;
  body: string;
  /** The version of the notice the adult ticked that they read; the tick counts only for the version in force (a new one must be read again). */
  noticeReadVersion: string | null;
}

export const EMPTY_DRAFT: StartDraft = { role: null, ageBand: null, subject: '', body: '', noticeReadVersion: null };

/**
 * The age bands the API listed that fit the answer: an adult learner is `ADULT` and a child is never (the API's own sentence for
 * `tutor_inquiry.age_band_invalid`; it checks again). The list itself comes from the capabilities.
 */
export function ageBandsFor(role: InquirerRole | null, capabilities: Pick<InquiryCapabilities, 'ageBands'>): AgeBand[] {
  if (role === null) return [];
  return capabilities.ageBands.filter((band) => (role === 'LEARNER' ? band === 'ADULT' : band !== 'ADULT'));
}

/** Changes the answer to "who is it for" and keeps the age band only while it still fits (an adult learner has exactly one). */
export function withRole(draft: StartDraft, role: InquirerRole, capabilities: Pick<InquiryCapabilities, 'ageBands'>): StartDraft {
  const bands = ageBandsFor(role, capabilities);
  const ageBand = draft.ageBand && bands.includes(draft.ageBand) ? draft.ageBand : bands.length === 1 ? (bands[0] ?? null) : null;
  return { ...draft, role, ageBand };
}

export type StartInvalid = 'roleRequired' | 'ageRequired' | 'bodyRequired' | 'bodyTooLong' | 'noticeRequired';

/** The text as it is sent: plain, no control characters (line breaks stay), no surrounding blanks (the server cleans it again). */
export const cleanBody = cleanDetails;

/** The first thing wrong with the draft, or null. `max` is `capabilities.firstMessageMaxChars`. */
export function validateStart(draft: StartDraft, capabilities: Pick<InquiryCapabilities, 'ageBands' | 'firstMessageMaxChars'>, notice: Pick<InquiryNotice, 'versionId'>): StartInvalid | null {
  if (draft.role === null) return 'roleRequired';
  if (draft.ageBand === null || !ageBandsFor(draft.role, capabilities).includes(draft.ageBand)) return 'ageRequired';
  const body = cleanBody(draft.body);
  if (body.length === 0) return 'bodyRequired';
  if (body.length > capabilities.firstMessageMaxChars) return 'bodyTooLong';
  if (draft.noticeReadVersion !== notice.versionId) return 'noticeRequired';
  return null;
}

/** The request body of `POST /tutor-inquiries`, or null when the draft is not valid. `ids` are the attempt's. */
export function buildStartRequest(
  tutorId: string,
  draft: StartDraft,
  capabilities: Pick<InquiryCapabilities, 'ageBands' | 'firstMessageMaxChars'>,
  notice: Pick<InquiryNotice, 'versionId'>,
  clientRequestId: string,
): StartRequest | null {
  if (validateStart(draft, capabilities, notice) !== null || draft.role === null || draft.ageBand === null) return null;
  return {
    tutorId,
    inquirerRole: draft.role,
    ageBand: draft.ageBand,
    ...(draft.subject ? { subjectName: draft.subject } : {}),
    body: cleanBody(draft.body),
    clientRequestId,
    familyNoticeVersionId: notice.versionId,
  };
}

/**
 * One `Idempotency-Key` and one `clientRequestId` per user action: a retry of the same first message (the connection dropped, the
 * answer was lost) reuses them so the API answers with the same inquiry and cannot open two; any change to the request is a new
 * action with new ids.
 */
export interface StartAttempt {
  idempotencyKey: string;
  clientRequestId: string;
  fingerprint: string;
}

export function startAttemptFor(previous: StartAttempt | null, body: Omit<StartRequest, 'clientRequestId'>, newId: () => string): StartAttempt {
  const fingerprint = JSON.stringify([body.tutorId, body.inquirerRole, body.ageBand, body.subjectName ?? '', body.body, body.familyNoticeVersionId]);
  return previous && previous.fingerprint === fingerprint ? previous : { idempotencyKey: newId(), clientRequestId: newId(), fingerprint };
}

/** What the person is shown after a failed start: the API's own sentence, or one generic line. Nothing is explained or guessed. */
export interface StartFailure {
  kind: 'offline' | 'noticeChanged' | 'rateLimited' | 'refused';
  detail: string | null;
  retryAfterSeconds: number | undefined;
}

export function classifyStartFailure(error: unknown): StartFailure {
  if (!(error instanceof ApiRequestError)) return { kind: 'refused', detail: null, retryAfterSeconds: undefined };
  const detail = error.problem?.detail ?? null;
  if (error.status === undefined && !error.problem) return { kind: 'offline', detail: null, retryAfterSeconds: undefined };
  // The notice was replaced while the form was open: the capabilities are read again and the person reads the new text.
  if (error.problem?.code === 'tutor_inquiry.notice_required') return { kind: 'noticeChanged', detail, retryAfterSeconds: undefined };
  if (error.status === 429) return { kind: 'rateLimited', detail, retryAfterSeconds: error.retryAfterSeconds };
  return { kind: 'refused', detail, retryAfterSeconds: undefined };
}

// --- one inquiry -------------------------------------------------------------------------------------------------------------

/** What the screen lets the person do now: write (`open`), only read (`readOnly`) or nothing more (`closed`). All from the API. */
export type InquiryState = 'open' | 'readOnly' | 'closed';

export function isClosed(status: string): boolean {
  return status === 'CLOSED' || status === 'BLOCKED';
}

export function inquiryState(view: Pick<InquiryView, 'canPost'> & { summary: Pick<InquirySummary, 'status'> }): InquiryState {
  if (isClosed(view.summary.status)) return 'closed';
  return view.canPost ? 'open' : 'readOnly';
}

/** A list row knows only open or closed: whether one is read-only comes with the inquiry itself (`canPost`). */
export function rowState(summary: Pick<InquirySummary, 'status'>): 'open' | 'closed' {
  return isClosed(summary.status) ? 'closed' : 'open';
}

/**
 * Why a closed inquiry is closed, said no more than the person already knows. A block is shown only to the person who made it (the
 * API answers the other side with a plain CLOSED and no reason), and a person is told "you closed it" only when it was them.
 */
export function closedNote(summary: Pick<InquirySummary, 'status' | 'closedReason' | 'myRole'>): 'blockedByMe' | 'closedByMe' | 'closed' {
  if (summary.status === 'BLOCKED') return 'blockedByMe';
  if (summary.closedReason && summary.closedReason === summary.myRole) return 'closedByMe';
  return 'closed';
}

/** Who the other side is, as the API describes them: the tutor to a family, only a role label to a tutor. */
export type Counterpart = { kind: 'tutor'; name: string | null } | { kind: 'family'; role: InquirerRole };

export function counterpartOf(summary: Pick<InquirySummary, 'myRole' | 'counterpart' | 'inquirerRole'>): Counterpart {
  if (summary.myRole === 'TUTOR') return { kind: 'family', role: summary.inquirerRole };
  return { kind: 'tutor', name: summary.counterpart.displayName ?? null };
}

/** The tutor to open a report about: only the family side has an id for the profile (a tutor learns no id of the family). */
export function reportableTutorId(summary: Pick<InquirySummary, 'myRole' | 'counterpart'>): string | null {
  return summary.myRole === 'TUTOR' ? null : (summary.counterpart.tutorId ?? null);
}

/** A message of the other side is reportable while it still has its words; the API decides again. */
export function canReportMessage(message: { mine: boolean; status: string }): boolean {
  return !message.mine && message.status !== 'HIDDEN';
}

// --- the unsent message --------------------------------------------------------------------------------------------------------

/** A later message: plain text, not blank, within the API's limit. */
export function sendable(text: string, maxLength: number): boolean {
  return text.trim().length > 0 && text.length <= maxLength;
}
