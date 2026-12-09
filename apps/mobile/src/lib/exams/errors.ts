import { ApiRequestError, problemOf } from '@/lib/api-error';

import type { SaveFailure } from './autosave';

/**
 * What an exam call's failure means. The API's own sentence is always what the student reads (`problem.detail`); the codes
 * only decide what the screen does next.
 */
const codeOf = (error: unknown): string | undefined => problemOf(error)?.code;

/** 403 `exam.feature_disabled`: the school has not switched exams on. */
export const isExamsOff = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 403 && codeOf(error) === 'exam.feature_disabled';

/**
 * The screen's attempt is no longer the caller's: another sign-in (409 `exam.attempt_changed`), or no attempt at all where one of
 * this run was asked for (404 `exam.attempt_not_found`). Ends the run; check it before `isExamGone`.
 */
export const isAttemptChanged = (error: unknown): boolean =>
  error instanceof ApiRequestError &&
  ((error.status === 409 && codeOf(error) === 'exam.attempt_changed') || (error.status === 404 && codeOf(error) === 'exam.attempt_not_found'));

/** A page of the paper is only ever believed for the run's own attempt (the page request does not name it). */
export function ownPage<T extends { attemptId: string }>(page: T, attemptId: string): T {
  if (page.attemptId !== attemptId) throw new ApiRequestError(409, { code: 'exam.attempt_changed', status: 409 } as never);
  return page;
}

/** 404: not (or no longer) this student's exam. */
export const isExamGone = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 404;

/** 409 `exam.attempt_closed` (time over or handed in) and `exam.closed` (the window is over). */
export const isAttemptClosed = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 409 && (codeOf(error) === 'exam.attempt_closed' || codeOf(error) === 'exam.closed');

/** 409 `exam.device_changed`: another device took the attempt. */
export const isDeviceChanged = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 409 && codeOf(error) === 'exam.device_changed';

/** 429 with a `Retry-After`: too many wrong access codes. */
export const retryAfterSeconds = (error: unknown): number | undefined => (error instanceof ApiRequestError && error.status === 429 ? Math.max(1, error.retryAfterSeconds ?? 60) : undefined);

/**
 * No definitive answer: the connection dropped or timed out, or something between answered for the school. The request may have
 * been carried out, so a screen must say that it could not be confirmed, never that nothing happened.
 */
export function isUnconfirmed(error: unknown): boolean {
  if (!(error instanceof ApiRequestError) || error.status === undefined) return true;
  return error.status === 408 || (error.status >= 500 && !error.problem?.detail);
}

/** 403 `exam.access_code_invalid`. */
export const isAccessCodeInvalid = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 403 && codeOf(error) === 'exam.access_code_invalid';

/** What a failed save means: try again later, the attempt is over or no longer this screen's, another device holds it, or the API refused this content. */
export function classifySaveFailure(error: unknown, fallback: string): SaveFailure {
  if (!(error instanceof ApiRequestError) || error.status === undefined) return { kind: 'retry' };
  if (isAttemptChanged(error)) return { kind: 'changed' };
  if (isExamGone(error)) return { kind: 'closed', unavailable: true };
  if (isAttemptClosed(error)) return { kind: 'closed' };
  if (isDeviceChanged(error)) return { kind: 'device' };
  if (error.status === 429) {
    return { kind: 'retry', ...(error.retryAfterSeconds !== undefined ? { afterMs: Math.max(1, error.retryAfterSeconds) * 1000 } : {}) };
  }
  // An expired session is renewed on the way; a server fault passes.
  if (error.status === 401 || error.status === 408 || error.status === 425 || error.status >= 500) return { kind: 'retry' };
  // 403 `exam.network_not_allowed` and anything else: the API's sentence, kept until the student changes something or retries.
  return { kind: 'rejected', message: problemOf(error)?.detail ?? fallback };
}
