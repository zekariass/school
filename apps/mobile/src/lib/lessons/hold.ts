/**
 * The `Idempotency-Key` of "hold this lesson". One key belongs to one unchanged request (the same learner, tutor, service, start
 * and length): a retry after an answer that never came (offline, timeout, 5xx) or while the server still runs the first request (409 `idempotency.in_progress`) keeps it, so the server can never make two holds; a
 * changed body, and any answer the server gave (a success, a 409 asking for the family notice, a taken slot, a 422, a 429), starts
 * a new one: the next press is a new request. The key is a random id and holds nothing of the body.
 */
import { IN_PROGRESS_CODE } from '@/lib/fees/pay-key';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';

import type { BookingCreate } from './types';

export type HoldAttempt = Attempt;

/** The key to send for this body: the kept one when it is the same request, else a new one. */
export const holdAttemptFor = (previous: HoldAttempt | null, body: BookingCreate, newKey: () => string): HoldAttempt => attemptFor(previous, body, newKey);

/** What is kept after a call ended: the attempt only when whether the hold was made is not known (no answer, or a 5xx). */
export function holdAttemptAfter(attempt: HoldAttempt, outcome: { ok: true } | { ok: false; status: number | undefined; code?: string | undefined }): HoldAttempt | null {
  if (outcome.ok) return null;
  // Also while the server says the first request with this key is still running (like the fees' `pay-key`).
  if (outcome.code === IN_PROGRESS_CODE) return attempt;
  return outcome.status === undefined || outcome.status >= 500 ? attempt : null;
}

/** The hold's request body: ids, an instant and a length. No name, no price, no zone. */
export function holdBody(input: { learnerId: string; tutorId: string; serviceId: string; startsAt: string; durationMinutes: number }): BookingCreate {
  return { learnerId: input.learnerId, tutorId: input.tutorId, serviceId: input.serviceId, startsAt: input.startsAt, durationMinutes: input.durationMinutes };
}
