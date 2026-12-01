import type { components } from '@school/api-client';

import { isPeriodSlot } from '@/lib/sync/operations';
import { isUuid } from '@/lib/sync/types';

/**
 * Opening a rotating code, and reading the live list. Pure.
 */

export type QrSessionView = components['schemas']['QrSessionView'];
export type QrSessionEntry = components['schemas']['QrSessionEntry'];
export type QrSessionDetail = components['schemas']['QrSessionDetail'];
type OpenClassRequest = components['schemas']['OpenClassQrSessionRequest'];
type OpenStaffRequest = components['schemas']['OpenStaffQrSessionRequest'];

/** Minutes a class code lives (the API's default is 15, the most 120). */
export const CLASS_DURATIONS = [5, 10, 15, 30, 60] as const;
export const DEFAULT_CLASS_DURATION = 15;
/** Minutes a staff code lives (default 60, at most 480). */
export const STAFF_DURATIONS = [30, 60, 120, 240] as const;
export const DEFAULT_STAFF_DURATION = 60;
/** "Late after": 0 is "nobody is marked late" (the field is left out). */
export const LATE_AFTER_CHOICES = [0, 5, 10, 15, 30] as const;

export interface OpenClassChoice {
  readonly slot: string;
  readonly subjectId: string | null;
  readonly durationMinutes: number;
  readonly lateAfterMinutes: number;
}

/** The request: a subject only for a period slot (the API refuses it elsewhere), `lateAfterMinutes` only when it is set. */
export function openClassRequest(choice: OpenClassChoice): OpenClassRequest {
  return {
    slot: choice.slot,
    ...(choice.subjectId && isUuid(choice.subjectId) && isPeriodSlot(choice.slot) ? { subjectId: choice.subjectId } : {}),
    durationMinutes: clamp(choice.durationMinutes, 1, 120),
    ...(choice.lateAfterMinutes > 0 ? { lateAfterMinutes: clamp(choice.lateAfterMinutes, 1, 600) } : {}),
  };
}

export interface OpenStaffChoice {
  readonly campusId: string | null;
  readonly durationMinutes: number;
  /** Null: the school's own setting (`attendance.staff.late_after_minutes`). */
  readonly lateAfterMinutes: number | null;
}

export function openStaffRequest(choice: OpenStaffChoice): OpenStaffRequest {
  return {
    ...(choice.campusId && isUuid(choice.campusId) ? { campusId: choice.campusId } : {}),
    durationMinutes: clamp(choice.durationMinutes, 1, 480),
    ...(choice.lateAfterMinutes !== null ? { lateAfterMinutes: clamp(choice.lateAfterMinutes, 0, 600) } : {}),
  };
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, Math.round(value)));
}

/** Whether the session still takes check-ins at `nowMs` (the server's closing time is the authority). */
export function isSessionOpen(session: Pick<QrSessionView, 'open' | 'status' | 'closesAt'>, nowMs: number): boolean {
  if (session.open === false || session.status === 'CLOSED') return false;
  const closes = Date.parse(session.closesAt);
  return !Number.isFinite(closes) || nowMs < closes;
}

/** Entries that are on the roll (a removed one is kept by the API with a flag, and shown struck out). */
export function acceptedCount(entries: readonly QrSessionEntry[]): number {
  return entries.filter((entry) => !entry.removed).length;
}

/** Newest first: the live list shows who just arrived at the top. */
export function newestFirst(entries: readonly QrSessionEntry[]): QrSessionEntry[] {
  return [...entries].sort((a, b) => Date.parse(b.checkedInAt) - Date.parse(a.checkedInAt));
}

/** How often an open display asks for its live list. */
export const LIVE_LIST_POLL_MS = 5_000;
/** Slower while the app is hidden or the list is not on screen. */
export const LIVE_LIST_IDLE_POLL_MS = 20_000;

/**
 * What to say when taking an entry off the roll failed: 409 `attendance.checkin_changed` (somebody changed the mark since:
 * it stays) and 404 `attendance.checkin_not_found` (already removed) each have their own words; anything else the API's
 * sentence.
 */
export type RemoveFailure = 'changed' | 'gone' | 'other';

export function removeFailure(status: number | undefined, code: string | undefined): RemoveFailure {
  if (code === 'attendance.checkin_changed' || status === 409) return 'changed';
  if (code === 'attendance.checkin_not_found' || status === 404) return 'gone';
  return 'other';
}

/** Why a code could not be shown (opening, or asking for the codes), by what the API said. */
export type OpenFailure = 'locked' | 'methodOff' | 'schoolNotActive' | 'forbidden' | 'closed' | 'other';

export function openFailure(status: number | undefined, code: string | undefined): OpenFailure {
  switch (code) {
    case 'attendance.session_locked':
      return 'locked';
    case 'attendance.method_disabled':
    case 'attendance.feature_disabled':
    case 'staff_attendance.disabled':
      return 'methodOff';
    case 'attendance.school_not_active':
      return 'schoolNotActive';
    case 'attendance.qr_session_closed':
      return 'closed';
    default:
      return status === 403 || status === 404 ? 'forbidden' : 'other';
  }
}
