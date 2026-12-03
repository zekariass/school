import { ApiRequestError, problemOf } from '@/lib/api-error';

import type { SaveFailure } from './autosave';

/** No answer at all (offline, timeout). */
export function isOfflineError(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;
}

export const isQuizOff = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'grading.feature_disabled';

/** 403 or 404: not (or no longer) for this person. */
export const isRefused = (error: unknown): boolean => error instanceof ApiRequestError && (error.status === 403 || error.status === 404);

/** What a failed save means: try again later, the attempt is over, or the API refused this content. */
export function classifySaveFailure(error: unknown, fallback: string): SaveFailure {
  if (!(error instanceof ApiRequestError) || error.status === undefined) return { kind: 'retry' };
  if (problemOf(error)?.code === 'quiz.attempt_closed' || error.status === 404) return { kind: 'closed' };
  if (error.status === 429) {
    return { kind: 'retry', ...(error.retryAfterSeconds !== undefined ? { afterMs: Math.max(1, error.retryAfterSeconds) * 1000 } : {}) };
  }
  // An expired session is renewed on the way; a server fault passes.
  if (error.status === 401 || error.status === 408 || error.status === 425 || error.status >= 500) return { kind: 'retry' };
  return { kind: 'rejected', message: problemOf(error)?.detail ?? fallback };
}
