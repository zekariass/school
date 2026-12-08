import { keyAfterFailure, keyFor, type SubmitKey } from '@/lib/feed/composer';

import type { Payable } from './checkout';

/**
 * The `Idempotency-Key` of "start paying". One key belongs to one unchanged request (the same payable): a retry after a failure
 * that gave no answer (offline, timeout, 5xx, a payment service that did not answer: 503 says "retry with the same key") reuses
 * it, also after the sheet or the screen was closed and opened again, so the server cannot start two payments. So does a retry
 * after 409 `idempotency.in_progress`: the first request with this key is still running on the server. Any other answer (a
 * success, a 404, another 409, a 422, a 429) ends the key: the next press is a new request. On top of this the server keeps one
 * live attempt per invoice and gives the payer's own open attempt back. The keys live in memory only and are dropped at sign-out
 * (`clearFeesMemory`).
 */

/** The server is still running the first request that carried this key. */
export const IN_PROGRESS_CODE = 'idempotency.in_progress';

export type StartCallResult = { ok: true } | { ok: false; status: number | undefined; code?: string | undefined };

const kept = new Map<string, SubmitKey>();

const idOf = (payable: Payable): string => `${payable.payableType}:${payable.payableId}`;

/** The key to send for this payable: the kept one when it is the same request, otherwise a new one. */
export function takePayKey(payable: Payable, newKey: () => string): string {
  const id = idOf(payable);
  const next = keyFor(kept.get(id) ?? null, { type: payable.payableType, id: payable.payableId }, newKey);
  kept.set(id, next);
  return next.key;
}

/** What happens to the key when the call ended: kept while whether it was carried out is not known, dropped otherwise. */
export function settlePayKey(payable: Payable, result: StartCallResult): void {
  const id = idOf(payable);
  const key = kept.get(id);
  if (!key) return;
  const after = result.ok ? null : result.code === IN_PROGRESS_CODE ? key : keyAfterFailure(key, result.status);
  if (after) kept.set(id, after);
  else kept.delete(id);
}

export function clearPayKeys(): void {
  kept.clear();
}
