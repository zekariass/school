import type { components } from "@school/api-client";
import { ApiRequestError } from "@/lib/api-error";
import { isPeriodSlot } from "./periods";

/**
 * QR check-in (M7e-b), pure helpers: the methods a school has on, the plain-language notice of the two known limits,
 * the form of a rotating-code session, the cards (credentials) and the API's refusals. Nothing here touches a token or
 * a code: those live in component memory only.
 */

type S = components["schemas"];

export type CredentialView = S["AttendanceCredentialView"];
export type CheckinMethodsView = S["CheckinMethods"];
export type SessionView = S["QrSessionView"];
export type SessionDetail = S["QrSessionDetail"];

// --- methods and the notice of the two known limits -------------------------------------------------------------

export const METHODS = ["MANUAL", "QR_ROTATING", "QR_STATIC"] as const;
export type Method = (typeof METHODS)[number];

export const hasMethod = (methods: readonly string[] | undefined, method: Method): boolean => !!methods && methods.includes(method);

/** The two limits every school is told about in plain words (D17, spec 134.5). */
export type Limit = "rotating" | "static";

/**
 * Which limit notices to show. In the settings (where a school switches the methods on) both are always shown, so the
 * school reads them before it chooses. On the cards page the card limit is always shown (a printed card is a static
 * code) and the rotating one when that method is on.
 */
export function limitNotices(context: "settings" | "cards", methods?: readonly string[]): Limit[] {
  if (context === "settings") return ["rotating", "static"];
  return hasMethod(methods, "QR_ROTATING") ? ["static", "rotating"] : ["static"];
}

/** The value of `attendance.methods.enabled` for the checkboxes: manual marking is always available, so it is always kept. */
export function methodsValue(selected: readonly string[]): Method[] {
  const chosen = new Set(selected);
  return METHODS.filter((m) => m === "MANUAL" || chosen.has(m));
}

/** Parses the editor's JSON text of the methods setting; anything unusable is the default (manual only). */
export function parseMethodsText(text: string): Method[] {
  try {
    const value: unknown = JSON.parse(text);
    if (Array.isArray(value)) return methodsValue(value.filter((v): v is string => typeof v === "string"));
  } catch {
    // fall through
  }
  return ["MANUAL"];
}

// --- opening a session --------------------------------------------------------------------------------------------

export const CLASS_SESSION = { defaultMinutes: 15, maxMinutes: 120 } as const;
export const STAFF_SESSION = { defaultMinutes: 60, maxMinutes: 480 } as const;
export const MAX_LATE_AFTER = 600;

export type SessionKind = "class" | "staff";

export interface SessionFormErrors {
  duration?: "invalid" | "range";
  late?: "invalid" | "range";
}

export type SessionForm = { ok: true; durationMinutes: number; lateAfterMinutes?: number } | { ok: false; errors: SessionFormErrors };

const WHOLE = /^\d{1,4}$/;

/**
 * Reads the two numbers of the opening form. An empty duration is the default of the kind; an empty late threshold means
 * "not set" (nobody late for a class; the school's setting for staff), which is why it is left out of the request.
 */
export function parseSessionForm(kind: SessionKind, durationText: string, lateText: string): SessionForm {
  const limits = kind === "class" ? CLASS_SESSION : STAFF_SESSION;
  const errors: SessionFormErrors = {};
  let durationMinutes: number = limits.defaultMinutes;
  const d = durationText.trim();
  if (d !== "") {
    if (!WHOLE.test(d)) errors.duration = "invalid";
    else {
      durationMinutes = Number(d);
      if (durationMinutes < 1 || durationMinutes > limits.maxMinutes) errors.duration = "range";
    }
  }
  let lateAfterMinutes: number | undefined;
  const l = lateText.trim();
  if (l !== "") {
    if (!WHOLE.test(l)) errors.late = "invalid";
    else {
      lateAfterMinutes = Number(l);
      if (lateAfterMinutes > MAX_LATE_AFTER) errors.late = "range";
    }
  }
  if (errors.duration || errors.late) return { ok: false, errors };
  return { ok: true, durationMinutes, ...(lateAfterMinutes !== undefined ? { lateAfterMinutes } : {}) };
}

export interface ClassSessionInput {
  slot: string;
  subjectId: string | null;
  durationMinutes: number;
  lateAfterMinutes?: number;
}

/** The request that opens a class code: a subject is sent only for a period roll (P1..P8), the API refuses it elsewhere. */
export function classSessionBody(input: ClassSessionInput): S["OpenClassQrSessionRequest"] {
  return {
    slot: input.slot,
    ...(isPeriodSlot(input.slot) && input.subjectId ? { subjectId: input.subjectId } : {}),
    durationMinutes: input.durationMinutes,
    ...(input.lateAfterMinutes !== undefined ? { lateAfterMinutes: input.lateAfterMinutes } : {}),
  };
}

export function staffSessionBody(input: { campusId: string | null; durationMinutes: number; lateAfterMinutes?: number }): S["OpenStaffQrSessionRequest"] {
  return {
    ...(input.campusId ? { campusId: input.campusId } : {}),
    durationMinutes: input.durationMinutes,
    ...(input.lateAfterMinutes !== undefined ? { lateAfterMinutes: input.lateAfterMinutes } : {}),
  };
}

/** Whether a session still takes check-ins (the API's flag, and a status that says so). */
export const sessionIsOpen = (session: Pick<SessionView, "open" | "status">): boolean => session.open === true && session.status === "OPEN";

/** Seconds the session has left at `nowMs` (server time), never negative. */
export function secondsUntilClose(session: Pick<SessionView, "closesAt">, nowMs: number): number {
  const closes = Date.parse(session.closesAt);
  return Number.isFinite(closes) ? Math.max(0, Math.floor((closes - nowMs) / 1000)) : 0;
}

// --- the API's refusals -------------------------------------------------------------------------------------------

/**
 * What a refusal of the QR calls means for the screen. The words always come from the API (`problem.detail`, already in
 * the reader's language); the kind only decides what else the screen does: a closed session stops the display, a changed
 * mark asks for a refresh and points to the manual roll, a locked roll points to the roll, and so on.
 */
export type QrProblemKind =
  | "closed"
  | "changed"
  | "notFound"
  | "methodOff"
  | "schoolInactive"
  | "featureOff"
  | "locked"
  | "credentialExists"
  | "rateLimited"
  | "denied"
  | "other";

const PROBLEM_KINDS: Record<string, QrProblemKind> = {
  "attendance.qr_session_closed": "closed",
  "attendance.checkin_changed": "changed",
  "attendance.checkin_not_found": "notFound",
  "attendance.credential_not_found": "notFound",
  "attendance.method_disabled": "methodOff",
  "attendance.school_not_active": "schoolInactive",
  "attendance.feature_disabled": "featureOff",
  "staff_attendance.disabled": "featureOff",
  "attendance.session_locked": "locked",
  "attendance.credential_exists": "credentialExists",
  "attendance.checkin_rate_limited": "rateLimited",
  "attendance.scan_rate_limited": "rateLimited",
};

export function qrProblemKind(error: unknown): QrProblemKind {
  if (!(error instanceof ApiRequestError)) return "other";
  const mapped = error.problem?.code ? PROBLEM_KINDS[error.problem.code] : undefined;
  if (mapped) return mapped;
  if (error.status === 403) return "denied";
  if (error.status === 404) return "notFound";
  return "other";
}

/**
 * The words of a check-in result code (`REJECTED_*`), as the message key under `school.attendanceQr.results`. The API
 * also sends the localized sentence in `detail`; this is the fallback when only the code is at hand.
 */
export const RESULT_KEYS = {
  ACCEPTED: "accepted",
  REJECTED_EXPIRED: "expired",
  REJECTED_NOT_ENROLLED: "notEnrolled",
  REJECTED_WINDOW: "window",
  REJECTED_DUPLICATE: "duplicate",
  REJECTED_CONFLICT: "conflict",
  REJECTED_REVOKED: "revoked",
  REJECTED_INVALID: "invalid",
} as const;

export type ResultKey = (typeof RESULT_KEYS)[keyof typeof RESULT_KEYS];

/** The key of a result code; a code this screen does not know is "invalid" (the least informative, never a success). */
export function resultKey(result: string | undefined): ResultKey {
  return Object.hasOwn(RESULT_KEYS, result ?? "") ? RESULT_KEYS[result as keyof typeof RESULT_KEYS] : "invalid";
}

// --- cards (credentials) ------------------------------------------------------------------------------------------

export const MIN_TTL_DAYS = 1;
export const MAX_TTL_DAYS = 1095;
export const DEFAULT_TTL_DAYS = 365;

export type TtlResult = { ok: true; ttlDays: number | undefined } | { ok: false };

/** An empty field is the API's default (365 days); otherwise a whole number of days from 1 to 1095. */
export function parseTtlDays(text: string): TtlResult {
  const t = text.trim();
  if (t === "") return { ok: true, ttlDays: undefined };
  if (!/^\d{1,4}$/.test(t)) return { ok: false };
  const days = Number(t);
  return days >= MIN_TTL_DAYS && days <= MAX_TTL_DAYS ? { ok: true, ttlDays: days } : { ok: false };
}

/** Reasons the person at the desk can give for revoking a card (the API also knows LEFT_SCHOOL, which only the system sets). */
export const REVOKE_REASONS = ["LOST", "SUSPECTED_COPY", "REPLACED", "OTHER"] as const;
/** Reasons for replacing a card with a new one (never LEFT_SCHOOL). */
export const REISSUE_REASONS = ["LOST", "REPLACED", "SUSPECTED_COPY", "OTHER"] as const;
export type CredentialReason = (typeof REVOKE_REASONS)[number] | "LEFT_SCHOOL";

/** The live credential of a list (newest first), if any: the one that can still be scanned. */
export const liveCredential = (list: readonly CredentialView[] | undefined): CredentialView | undefined => list?.find((c) => c.state === "LIVE");

/** A live credential that two scanners read within a minute: a copy may be in use. */
export const isSuspected = (c: Pick<CredentialView, "state" | "suspectedCopyAt">): boolean => c.state === "LIVE" && !!c.suspectedCopyAt;

export const CREDENTIAL_STATES = ["LIVE", "EXPIRED", "REVOKED"] as const;
export type CredentialState = (typeof CREDENTIAL_STATES)[number];

export const isCredentialState = (value: string): value is CredentialState => (CREDENTIAL_STATES as readonly string[]).includes(value);

/** A live card that stops working within `days` days: worth a nudge to print a new one. */
export function expiresSoon(c: Pick<CredentialView, "state" | "expiresAt">, nowMs: number, days = 30): boolean {
  if (c.state !== "LIVE") return false;
  const ends = Date.parse(c.expiresAt);
  return Number.isFinite(ends) && ends - nowMs <= days * 86_400_000;
}

/** The filters of the school's card list (the Cards tab). `state` of "ALL" lists every state. */
export interface CardFilters {
  kind: "ALL" | "STUDENT" | "STAFF";
  state: "ALL" | CredentialState;
  suspectedCopy: boolean;
}

export const DEFAULT_CARD_FILTERS: CardFilters = { kind: "ALL", state: "LIVE", suspectedCopy: false };

/** The query of `GET /attendance/credentials` for the filters (only what is set). */
export function cardQuery(filters: CardFilters): { kind?: string; state?: string; suspectedCopy?: boolean } {
  return {
    ...(filters.kind !== "ALL" ? { kind: filters.kind } : {}),
    ...(filters.state !== "ALL" ? { state: filters.state } : {}),
    ...(filters.suspectedCopy ? { suspectedCopy: true } : {}),
  };
}

/** The place a card belongs to in the workspace: a student's page (staff cards have none yet: the staff page's dialog). */
export const studentPath = (slug: string, studentId: string): string => `/s/${encodeURIComponent(slug)}/students/${studentId}`;
