import { keyAfterFailure, keyFor, type SubmitKey } from '@/lib/feed/composer';

import type { Payable } from './checkout';

/**
 * The `Idempotency-Key` of "start paying". One key belongs to one unchanged request (the same payable): a retry after a failure
 * that gave no answer (offline, timeout, 5xx, a payment service that did not answer: 503 says "retry with the same key") reuses
 * it, also after the sheet or the screen was closed and opened again, so the server cannot start two payments. Any answer the
 * server gave (a success, a 404, a 409, a 422, a 429) ends the key: the next press is a new request. On top of this the server
 * keeps one live attempt per invoice and gives the payer's own open attempt back. The keys live in memory only and are dropped
 * at sign-out (`clearFeesMemory`).
 */

const kept = new Map<string, SubmitKey>();

const idOf = (payable: Payable): string => `${payable.payableType}:${payable.payableId}`;

/** The key to send for this payable: the kept one when it is the same request, otherwise a new one. */
export function takePayKey(payable: Payable, newKey: () => string): string {
  const id = idOf(payable);
  const next = keyFor(kept.get(id) ?? null, { type: payable.payableType, id: payable.payableId }, newKey);
  kept.set(id, next);
  return next.key;
}

/** What happens to the key when the call ended: dropped after an answer, kept after a failure without one. */
export function settlePayKey(payable: Payable, result: { ok: true } | { ok: false; status: number | undefined }): void {
  const id = idOf(payable);
  const key = kept.get(id);
  if (!key) return;
  const after = result.ok ? null : keyAfterFailure(key, result.status);
  if (after) kept.set(id, after);
  else kept.delete(id);
}

export function clearPayKeys(): void {
  kept.clear();
}
