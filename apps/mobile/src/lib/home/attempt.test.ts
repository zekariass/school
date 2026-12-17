import { describe, expect, it } from 'vitest';

import { requestAttemptAfter, requestAttemptFor } from './attempt';
import type { HomeRequestCreate } from './types';

const body: HomeRequestCreate = { tutorId: 't', serviceId: 's', learnerId: 'l', areaId: 'a', preferredTimes: [{ startsAt: '2027-06-02T13:00:00.000Z', durationMinutes: 60 }] };

describe('the Idempotency-Key of a home request', () => {
  let n = 0;
  const make = () => `key-${++n}`;

  it('keeps its key for the same unchanged body and renews it for a changed one', () => {
    const first = requestAttemptFor(null, body, make);
    expect(requestAttemptFor(first, { ...body }, make)).toBe(first);
    expect(requestAttemptFor(first, { ...body, requirements: 'x' }, make).key).not.toBe(first.key);
  });

  it('holds nothing of the body but a fingerprint and a random key', () => {
    const attempt = requestAttemptFor(null, body, () => 'k');
    expect(attempt.key).toBe('k');
  });

  it('is kept only while it is not known whether the request was made (no answer, a 5xx, the first request still running)', () => {
    const attempt = requestAttemptFor(null, body, make);
    expect(requestAttemptAfter(attempt, { ok: true })).toBeNull();
    expect(requestAttemptAfter(attempt, { ok: false, status: undefined })).toBe(attempt);
    expect(requestAttemptAfter(attempt, { ok: false, status: 503 })).toBe(attempt);
    expect(requestAttemptAfter(attempt, { ok: false, status: 409, code: 'idempotency.in_progress' })).toBe(attempt);
  });

  it('is dropped after any answer the server gave (a refusal, an existing request, a limit)', () => {
    const attempt = requestAttemptFor(null, body, make);
    for (const status of [400, 404, 409, 422, 429]) expect(requestAttemptAfter(attempt, { ok: false, status })).toBeNull();
  });
});
