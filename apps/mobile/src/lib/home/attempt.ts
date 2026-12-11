/**
 * The `Idempotency-Key` of "ask for a home lesson". One key belongs to one unchanged request body (the same learner, tutor, service,
 * area, times and words): a retry after an answer that never came (offline, timeout, 5xx) or while the server still runs the first
 * request (409 `idempotency.in_progress`) keeps it, so the server can never make two requests; a changed body, and any answer the
 * server gave (a success, a refusal, a limit), starts a new one. The key is a random id and holds nothing of the body.
 */
import { IN_PROGRESS_CODE } from '@/lib/fees/pay-key';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';

import type { HomeRequestCreate } from './types';

export type RequestAttempt = Attempt;

/** The key to send for this body: the kept one when it is the same request, else a new one. */
export const requestAttemptFor = (previous: RequestAttempt | null, body: HomeRequestCreate, newKey: () => string): RequestAttempt => attemptFor(previous, body, newKey);

/** What is kept after a call ended: the attempt only when whether the request was made is not known (no answer, or a 5xx). */
export function requestAttemptAfter(attempt: RequestAttempt, outcome: { ok: true } | { ok: false; status: number | undefined; code?: string | undefined }): RequestAttempt | null {
  if (outcome.ok) return null;
  if (outcome.code === IN_PROGRESS_CODE) return attempt;
  return outcome.status === undefined || outcome.status >= 500 ? attempt : null;
}
