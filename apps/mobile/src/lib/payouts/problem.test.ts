import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { payoutProblemKind } from './problem';

const problem = (status: number, detail: string) => ({ type: 'about:blank', title: 'x', detail, status }) as never;

describe('how a refusal of a payout call is told', () => {
  it("shows the API's own sentence (problem.detail) for any refusal that has one", () => {
    expect(payoutProblemKind(new ApiRequestError(409, problem(409, 'You already have an open payout request.')))).toEqual({ kind: 'detail', detail: 'You already have an open payout request.', waitSeconds: undefined });
    expect(payoutProblemKind(new ApiRequestError(422, problem(422, 'The smallest payout is 1,000.00.')))).toMatchObject({ kind: 'detail' });
  });

  it('adds the wait of a 429 and only of a 429', () => {
    expect(payoutProblemKind(new ApiRequestError(429, problem(429, 'Too many requests.'), { retryAfterSeconds: 30 }))).toEqual({ kind: 'detail', detail: 'Too many requests.', waitSeconds: 30 });
    expect(payoutProblemKind(new ApiRequestError(503, problem(503, 'Try later.'), { retryAfterSeconds: 30 }))).toMatchObject({ waitSeconds: undefined });
  });

  it('says "no connection" when the call got no answer, and falls back to the screen sentence otherwise', () => {
    expect(payoutProblemKind(new ApiRequestError(undefined, undefined))).toEqual({ kind: 'noConnection' });
    expect(payoutProblemKind(new ApiRequestError(500, undefined))).toEqual({ kind: 'fallback' });
    expect(payoutProblemKind(new Error('boom'))).toEqual({ kind: 'fallback' });
  });

  it('never reads anything of the request that failed (nothing the person typed can be echoed)', () => {
    const error = new ApiRequestError(422, undefined);
    Object.assign(error, { body: { accountNumber: 'ZZCANARY' } });
    expect(JSON.stringify(payoutProblemKind(error))).not.toContain('CANARY');
  });
});
