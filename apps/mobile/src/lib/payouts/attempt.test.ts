import { describe, expect, it } from 'vitest';

import { payoutAttemptAfter, payoutAttemptFor } from './attempt';
import type { PayoutCreate } from './types';

const body: PayoutCreate = { accountId: 'a1', amountMinor: 150000, currencyCode: 'KES' };

describe('the Idempotency-Key of a payout request', () => {
  let n = 0;
  const make = () => `key-${++n}`;

  it('keeps its key for the same unchanged body and renews it for a changed one', () => {
    const first = payoutAttemptFor(null, body, make);
    expect(payoutAttemptFor(first, { ...body }, make)).toBe(first);
    expect(payoutAttemptFor(first, { ...body, amountMinor: 150001 }, make).key).not.toBe(first.key);
    expect(payoutAttemptFor(first, { ...body, accountId: 'a2' }, make).key).not.toBe(first.key);
  });

  it('holds nothing of the body but a fingerprint and a random key', () => {
    expect(payoutAttemptFor(null, body, () => 'k').key).toBe('k');
  });

  it('is kept only while it is not known whether the request was made (no answer, a 5xx, the first request still running)', () => {
    const attempt = payoutAttemptFor(null, body, make);
    expect(payoutAttemptAfter(attempt, { ok: true })).toBeNull();
    expect(payoutAttemptAfter(attempt, { ok: false, status: undefined })).toBe(attempt);
    expect(payoutAttemptAfter(attempt, { ok: false, status: 503 })).toBe(attempt);
    expect(payoutAttemptAfter(attempt, { ok: false, status: 409, code: 'idempotency.in_progress' })).toBe(attempt);
  });

  it('is dropped after any answer the server gave (an open request, a balance that moved, a limit)', () => {
    const attempt = payoutAttemptFor(null, body, make);
    for (const status of [400, 404, 409, 422, 429]) expect(payoutAttemptAfter(attempt, { ok: false, status })).toBeNull();
  });
});
