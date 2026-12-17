import { ApiRequestError, isTransportFailure, problemOf } from '@/lib/api-error';

/**
 * How a refusal of a payout call is told (M49p): the API's own localized `problem.detail` whenever it sent one (a limit, an open
 * request, a balance that moved, an unverified account, a number it did not accept), "no connection" when the call never got an
 * answer, and the screen's fixed sentence otherwise. A 429 adds the wait the API asked for. Nothing is read from the request that
 * failed, so a refusal can never echo what the person typed.
 */
export type PayoutProblemKind = { kind: 'detail'; detail: string; waitSeconds: number | undefined } | { kind: 'noConnection' } | { kind: 'fallback' };

export function payoutProblemKind(error: unknown): PayoutProblemKind {
  const detail = problemOf(error)?.detail;
  if (detail) return { kind: 'detail', detail, waitSeconds: error instanceof ApiRequestError && error.status === 429 ? error.retryAfterSeconds : undefined };
  return isTransportFailure(error) ? { kind: 'noConnection' } : { kind: 'fallback' };
}
