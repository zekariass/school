import { describe, expect, it, vi } from 'vitest';

import { stepUpReasonOf, withStepUp, type StepUpPrompt } from './step-up';

const problem = (code: string, status = 403) =>
  new Response(JSON.stringify({ type: 'about:blank', title: 'Forbidden', status, code }), {
    status,
    headers: { 'content-type': 'application/problem+json' },
  });

const ok = () => new Response('{"ok":true}', { status: 200, headers: { 'content-type': 'application/json' } });

describe('stepUpReasonOf', () => {
  it('reads only 403 problems with a step-up or verification code', async () => {
    expect(await stepUpReasonOf(problem('mfa.step_up_required'))).toBe('step_up');
    expect(await stepUpReasonOf(problem('mfa.verification_required'))).toBe('verify');
    expect(await stepUpReasonOf(problem('mfa.enrolment_required'))).toBeNull();
    expect(await stepUpReasonOf(problem('class.access_denied'))).toBeNull();
    expect(await stepUpReasonOf(problem('mfa.step_up_required', 400))).toBeNull();
    expect(await stepUpReasonOf(new Response('nope', { status: 403 }))).toBeNull();
    expect(await stepUpReasonOf(ok())).toBeNull();
  });
});

describe('withStepUp', () => {
  it('asks once and repeats the same request, body included', async () => {
    const bodies: string[] = [];
    const base = vi.fn(async (input: RequestInfo | URL) => {
      bodies.push(await (input as Request).text());
      return bodies.length === 1 ? problem('mfa.step_up_required') : ok();
    });
    const prompt = vi.fn<StepUpPrompt>(async () => true);
    const fetch = withStepUp(base as unknown as typeof globalThis.fetch, () => prompt);
    const response = await fetch(new Request('http://api.test/x', { method: 'POST', body: '{"userId":"1"}', headers: { 'idempotency-key': 'k' } }));
    expect(response.status).toBe(200);
    expect(prompt).toHaveBeenCalledWith('step_up');
    expect(bodies).toEqual(['{"userId":"1"}', '{"userId":"1"}']);
    const second = base.mock.calls[1]?.[0] as Request;
    expect(second.headers.get('idempotency-key')).toBe('k');
  });

  it('returns the refusal when the person gives up, or when there is nobody to ask', async () => {
    const base = vi.fn(async () => problem('mfa.verification_required'));
    const declined = withStepUp(base as unknown as typeof globalThis.fetch, () => async () => false);
    expect((await declined('http://api.test/x')).status).toBe(403);
    expect(base).toHaveBeenCalledTimes(1);
    const nobody = withStepUp(base as unknown as typeof globalThis.fetch, () => null);
    expect((await nobody('http://api.test/x')).status).toBe(403);
    const failing = withStepUp(base as unknown as typeof globalThis.fetch, () => async () => {
      throw new Error('closed');
    });
    expect((await failing('http://api.test/x')).status).toBe(403);
  });

  it('leaves every other answer alone', async () => {
    const base = vi.fn(async () => problem('mfa.enrolment_required'));
    const prompt = vi.fn<StepUpPrompt>(async () => true);
    const fetch = withStepUp(base as unknown as typeof globalThis.fetch, () => prompt);
    expect((await fetch('http://api.test/x')).status).toBe(403);
    expect(prompt).not.toHaveBeenCalled();
  });

  it('shares one prompt between refusals that arrive together', async () => {
    let proved = false;
    const base = vi.fn(async () => (proved ? ok() : problem('mfa.step_up_required')));
    let resolve: (value: boolean) => void = () => {};
    const prompt = vi.fn<StepUpPrompt>(
      () =>
        new Promise<boolean>((r) => {
          resolve = r;
        }),
    );
    const fetch = withStepUp(base as unknown as typeof globalThis.fetch, () => prompt);
    const both = Promise.all([fetch('http://api.test/a'), fetch('http://api.test/b')]);
    await vi.waitFor(() => expect(prompt).toHaveBeenCalledTimes(1));
    await new Promise((r) => setTimeout(r, 0));
    proved = true;
    resolve(true);
    const [a, b] = await both;
    expect([a.status, b.status]).toEqual([200, 200]);
    expect(prompt).toHaveBeenCalledTimes(1);
  });
});
