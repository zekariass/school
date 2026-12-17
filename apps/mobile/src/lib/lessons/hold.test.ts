import { describe, expect, it } from 'vitest';

import { holdAttemptAfter, holdAttemptFor, holdBody } from './hold';

const body = holdBody({ learnerId: 'l', tutorId: 't', serviceId: 's', startsAt: '2030-01-02T10:00:00.000Z', durationMinutes: 30 });
let n = 0;
const make = () => `key-${++n}`;

describe('the key of a hold', () => {
  it('sends ids, an instant and a length and nothing else (no name, price or zone)', () => {
    expect(Object.keys(body).sort()).toEqual(['durationMinutes', 'learnerId', 'serviceId', 'startsAt', 'tutorId']);
  });

  it('is kept for the same body and renewed for a changed one', () => {
    const first = holdAttemptFor(null, body, make);
    expect(holdAttemptFor(first, { ...body }, make)).toBe(first);
    expect(holdAttemptFor(first, { ...body, durationMinutes: 45 }, make).key).not.toBe(first.key);
    expect(holdAttemptFor(first, { ...body, learnerId: 'other' }, make).key).not.toBe(first.key);
  });

  it('is kept only after an answer that never came (offline, timeout, 5xx)', () => {
    const attempt = holdAttemptFor(null, body, make);
    expect(holdAttemptAfter(attempt, { ok: false, status: undefined })).toBe(attempt);
    expect(holdAttemptAfter(attempt, { ok: false, status: 500 })).toBe(attempt);
    expect(holdAttemptAfter(attempt, { ok: false, status: 503 })).toBe(attempt);
  });

  it('is kept while the server says the first request with this key is still running', () => {
    const attempt = holdAttemptFor(null, body, make);
    expect(holdAttemptAfter(attempt, { ok: false, status: 409, code: 'idempotency.in_progress' })).toBe(attempt);
    expect(holdAttemptAfter(attempt, { ok: false, status: 409, code: 'tutoring.slot_taken' })).toBeNull();
  });

  it('ends with any answer the server gave: a success, the notice, a taken slot, a 422, a 429', () => {
    const attempt = holdAttemptFor(null, body, make);
    expect(holdAttemptAfter(attempt, { ok: true })).toBeNull();
    for (const status of [400, 404, 409, 422, 429]) expect(holdAttemptAfter(attempt, { ok: false, status })).toBeNull();
  });
});
