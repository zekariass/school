import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { outcomeOfApi, outcomeOfUpload } from './outcome';

describe('a picture that could not be uploaded', () => {
  it('is tried again later when the phone could not reach storage', () => {
    expect(outcomeOfUpload('network')).toEqual({ kind: 'retry' });
    expect(outcomeOfUpload('timeout')).toEqual({ kind: 'retry' });
  });
  it('is final, with only a plain code, when the school cannot use the file (never what a scanner found)', () => {
    for (const reason of ['rejected', 'quarantined', 'processing'] as const) {
      expect(outcomeOfUpload(reason, { code: 'media.quarantined', detail: 'Eicar-Test-Signature' } as never)).toEqual({ kind: 'final', problem: { code: `upload.${reason}` } });
    }
  });
  it('sorts another answer of the API like any other', () => {
    expect(outcomeOfUpload('other', { status: 429, code: 'x' } as never).kind).toBe('retry');
    expect(outcomeOfUpload('other', { status: 403, code: 'x' } as never).kind).toBe('final');
    expect(outcomeOfUpload('other').kind).toBe('retry');
  });
});

describe('an answer of the hand-in call', () => {
  it('tries again when there was no answer, 408, 425, 429, 5xx or 401, honouring Retry-After', () => {
    expect(outcomeOfApi(new ApiRequestError(undefined)).kind).toBe('retry');
    for (const status of [401, 408, 425, 429, 500, 503]) expect(outcomeOfApi(new ApiRequestError(status)).kind).toBe('retry');
    expect(outcomeOfApi(new ApiRequestError(429, undefined, { retryAfterSeconds: 30 }))).toMatchObject({ kind: 'retry', retryAfterMs: 30_000 });
  });
  it('stops at any other 4xx and keeps the API words', () => {
    const outcome = outcomeOfApi(new ApiRequestError(409, { code: 'assignments.past_due', title: 'Too late', detail: 'The deadline has passed.', status: 409 } as never));
    expect(outcome).toEqual({ kind: 'final', problem: { status: 409, code: 'assignments.past_due', title: 'Too late', detail: 'The deadline has passed.' } });
    expect(outcomeOfApi(new ApiRequestError(404)).kind).toBe('final');
  });
});
