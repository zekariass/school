import { readFileSync } from 'node:fs';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { classifySaveFailure, isAttemptChanged, ownPage } from './errors';
import { reportExamSignals, saveExamAnswers, startExam, submitExam } from './requests';
import { SIGNAL_DELAY_MS, SignalOutbox } from './signals';

const post = vi.fn(async () => ({ data: {}, response: { ok: true, status: 200 } }));
const put = vi.fn(async () => ({ data: {}, response: { ok: true, status: 200 } }));
vi.mock('@/lib/api', () => ({ api: { POST: (...args: unknown[]) => post(...(args as [])), PUT: (...args: unknown[]) => put(...(args as [])), GET: vi.fn() } }));

const problem = (status: number, code: string) => new ApiRequestError(status, { code, status } as never);
const bodyOf = (call: ReturnType<typeof vi.fn>) => (call.mock.calls.at(-1) as unknown as [string, { body: Record<string, unknown> }])[1].body;

describe('naming the attempt the screen shows', () => {
  beforeEach(() => vi.clearAllMocks());

  it('is sent on a take-back, a save, a hand in and the signals, and not on a start from the introduction', async () => {
    await startExam('s', 'x', 'key', 'CODE');
    expect(bodyOf(post)).toEqual({ deviceKey: 'key', accessCode: 'CODE' });
    await startExam('s', 'x', 'key', undefined, 'att');
    expect(bodyOf(post)).toEqual({ deviceKey: 'key', attemptId: 'att' });
    await saveExamAnswers('s', 'x', 'key', 'att', 3, []);
    expect(bodyOf(put)).toEqual({ deviceKey: 'key', attemptId: 'att', sequence: 3, answers: [] });
    await submitExam('s', 'x', 'key', 'att');
    expect(bodyOf(post)).toEqual({ deviceKey: 'key', attemptId: 'att' });
    await reportExamSignals('s', 'x', 'key', 'att', []);
    expect(bodyOf(post)).toEqual({ deviceKey: 'key', attemptId: 'att', signals: [] });
  });

  it('reads another sign-in as the end of the run, not as an exam that is gone or a failure to retry', () => {
    for (const error of [problem(409, 'exam.attempt_changed'), problem(404, 'exam.attempt_not_found')]) {
      expect(isAttemptChanged(error)).toBe(true);
      expect(classifySaveFailure(error, 'x')).toEqual({ kind: 'changed' });
    }
    expect(isAttemptChanged(problem(409, 'exam.device_changed'))).toBe(false);
    expect(isAttemptChanged(problem(404, 'exam.sitting_not_found'))).toBe(false);
  });

  it("believes a page only of the run's own attempt", () => {
    expect(ownPage({ attemptId: 'att' }, 'att')).toEqual({ attemptId: 'att' });
    expect(() => ownPage({ attemptId: 'other' }, 'att')).toThrow(ApiRequestError);
  });

  it('sends no signal after the outbox was discarded', async () => {
    vi.useFakeTimers();
    const send = vi.fn(async () => undefined);
    const outbox = new SignalOutbox({ send, classify: () => 'retry', now: () => '2026-03-01T08:00:00Z' });
    outbox.note('FOCUS_LOST');
    outbox.discard();
    outbox.note('FOCUS_RETURNED');
    await vi.advanceTimersByTimeAsync(SIGNAL_DELAY_MS);
    await outbox.stop();
    expect(send).not.toHaveBeenCalled();
    vi.useRealTimers();
  });

  // The runner is a component (not run by vitest here): every page read must pass the check above.
  it('reads the paper in the runner only through the checked read', () => {
    const runner = readFileSync(new URL('../../components/exams/exam-runner.tsx', import.meta.url), 'utf8');
    expect(runner.match(/fetchExamPage\(/g)).toHaveLength(1);
    expect(runner).toContain('ownPage(await fetchExamPage(');
  });
});
