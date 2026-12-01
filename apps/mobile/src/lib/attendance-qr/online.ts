import type { OwnKey } from './labels';
import { isRateLimited, readCheckinBody, type CheckinOutcome } from './results';

/**
 * Reads the HTTP answer of an online check-in (a student's or staff member's own check-in, or a manager's staff-card scan)
 * into one of four things the screen knows what to do with. Pure.
 *
 * - 200 / 409 with a `CheckinResult` body: a result (accepted, or a refusal that was logged).
 * - 429: too many tries; wait.
 * - 404: a session or school this account cannot see (a code of another school looks like this: nothing more is said).
 * - anything else (403 `attendance.checkin_not_allowed`, `attendance.method_disabled`, 5xx...): refused, with the code.
 */

export type OnlineAnswer =
  | { readonly kind: 'result'; readonly outcome: CheckinOutcome }
  | { readonly kind: 'throttled'; readonly retryAfterSeconds: number | null }
  | { readonly kind: 'not-found' }
  | { readonly kind: 'refused'; readonly status: number; readonly code: string | null; readonly detail: string | null };

function asRecord(value: unknown): Record<string, unknown> | null {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}

export function classifyAnswer(status: number, body: unknown, retryAfterSeconds?: number): OnlineAnswer {
  if (status === 200 || status === 409) {
    const outcome = readCheckinBody(body);
    if (outcome) return { kind: 'result', outcome };
  }
  const problem = asRecord(body);
  const code = typeof problem?.code === 'string' ? problem.code : null;
  if (isRateLimited(status, code ?? undefined)) return { kind: 'throttled', retryAfterSeconds: retryAfterSeconds ?? null };
  if (status === 404) return { kind: 'not-found' };
  return { kind: 'refused', status, code, detail: typeof problem?.detail === 'string' && problem.detail !== '' ? problem.detail : null };
}

/** The catalog key (after `mobile.attendanceQr.`) for a refusal that wrote nothing. */
export function refusalKey(answer: Extract<OnlineAnswer, { kind: 'refused' | 'not-found' }>): OwnKey {
  if (answer.kind === 'not-found') return 'own.notFound';
  switch (answer.code) {
    case 'attendance.checkin_not_allowed':
      return 'own.notAllowed';
    case 'attendance.method_disabled':
    case 'attendance.feature_disabled':
    case 'staff_attendance.disabled':
      return 'own.methodOff';
    case 'attendance.school_not_active':
      return 'own.schoolNotActive';
    default:
      return 'own.failed';
  }
}
