import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiRequestError } from '@/lib/api-error';

import { draftsFrom, entryFor, isAnswered, matchLeft, numericDraft, shownOrder, toggleOption } from './answers';
import { Autosave, RETRY_BASE_MS, SAVE_DELAY_MS, type SaveFailure, type SaveStatus } from './autosave';
import { advanceClock, clockFrom, formatRemaining, newerClock, remainingMs, warningFor } from './clock';
import { classifySaveFailure } from './errors';
import type { SaveRequest } from './types';

const problem = (status: number, code: string, retryAfterSeconds?: number) =>
  new ApiRequestError(status, { status, code, title: 't', detail: "The API's sentence." } as never, { retryAfterSeconds });

describe("a student's answers", () => {
  it('start from what was saved, with the typed text of a number kept', () => {
    const drafts = draftsFrom(
      [
        { id: 'q1', type: 'NUMERIC' },
        { id: 'q2', type: 'ESSAY' },
      ],
      [{ questionId: 'q1', answer: { number: 2.5 } }],
    );
    expect(drafts.q1).toEqual({ answer: { number: 2.5 }, numberText: '2.5' });
    expect(drafts.q2).toEqual({ answer: {} });
  });

  it('take a comma or a point in a number, and send nothing while it is not a number', () => {
    expect(numericDraft('3,25')).toEqual({ draft: { answer: { number: 3.25 }, numberText: '3,25' }, invalid: false });
    expect(numericDraft('-')).toEqual({ draft: { answer: {}, numberText: '-' }, invalid: true });
    expect(numericDraft('1.1234567').invalid).toBe(true);
    expect(numericDraft('').invalid).toBe(false);
  });

  it('count as answered only with something in them, and clear a question with an entry without an answer', () => {
    expect(isAnswered({ answer: { value: false } })).toBe(true);
    expect(isAnswered({ answer: { number: 0 } })).toBe(true);
    expect(isAnswered({ answer: { text: '   ' } })).toBe(false);
    expect(entryFor('q', { answer: {} })).toEqual({ questionId: 'q' });
    expect(entryFor('q', { answer: { optionId: 'a' } })).toEqual({ questionId: 'q', answer: { optionId: 'a' } });
  });

  it('tick choices, match items and keep an order', () => {
    expect(toggleOption({ optionIds: ['a'] }, 'b', true)).toEqual({ optionIds: ['a', 'b'] });
    expect(toggleOption({ optionIds: ['a'] }, 'a', false)).toEqual({});
    expect(matchLeft({ pairs: [{ leftId: 'l', rightId: 'x' }] }, 'l', 'y')).toEqual({ pairs: [{ leftId: 'l', rightId: 'y' }] });
    expect(matchLeft({ pairs: [{ leftId: 'l', rightId: 'x' }] }, 'l', '')).toEqual({});
    expect(shownOrder({}, ['c', 'a', 'b'])).toEqual(['c', 'a', 'b']);
    expect(shownOrder({ order: ['b', 'c'] }, ['c', 'a', 'b'])).toEqual(['b', 'c', 'a']);
  });
});

describe('the countdown', () => {
  const clock = clockFrom({ serverTime: '2026-03-01T08:00:00Z', deadlineAt: '2026-03-01T08:10:00Z' }, 1000);

  it("runs from the server's time and the monotonic clock only", () => {
    expect(remainingMs(clock, 1000)).toBe(600_000);
    expect(remainingMs(clock, 61_000)).toBe(540_000);
    expect(remainingMs(clock, 10_000_000)).toBe(0);
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2031-01-01T00:00:00Z'));
    expect(remainingMs(clock, 1000)).toBe(600_000);
    vi.useRealTimers();
  });

  it('has none without a deadline, and takes the newest server answer', () => {
    expect(remainingMs(clockFrom({ serverTime: '2026-03-01T08:00:00Z' }, 0), 5000)).toBeNull();
    const later = clockFrom({ serverTime: '2026-03-01T08:01:00Z', deadlineAt: '2026-03-01T08:02:00Z' }, 61_000);
    expect(newerClock(clock, later)).toBe(later);
    expect(newerClock(later, clock)).toBe(later);
  });

  it('never winds back for an answer that was slow to arrive, while its deadline stands', () => {
    // Made 20 seconds after the first, it arrives 50 seconds later still.
    const slow = clockFrom({ serverTime: '2026-03-01T08:00:20Z', deadlineAt: '2026-03-01T08:15:00Z' }, 71_000);
    const after = advanceClock(clock, slow);
    expect(remainingMs(after, 71_000)).toBe(15 * 60_000 - 70_000);
    // An answer whose time is ahead of the estimate (the monotonic clock stood still) moves it forward.
    const woke = advanceClock(after, clockFrom({ serverTime: '2026-03-01T08:05:00Z', deadlineAt: '2026-03-01T08:06:00Z' }, 72_000));
    expect(remainingMs(woke, 72_000)).toBe(60_000);
  });

  it('is written in whole seconds and warns at five minutes, one minute and zero', () => {
    expect(formatRemaining(3_909_000)).toBe('1:05:09');
    expect(formatRemaining(7_001)).toBe('0:08');
    expect(formatRemaining(0)).toBe('0:00');
    expect([warningFor(null), warningFor(600_000), warningFor(299_000), warningFor(59_000), warningFor(0)]).toEqual([null, null, 'five', 'one', 'up']);
  });
});

describe('what a failed save means', () => {
  it('retries a lost connection, a server fault and a rate limit, ends on a closed attempt and shows a refusal', () => {
    expect(classifySaveFailure(new TypeError('offline'), 'x')).toEqual({ kind: 'retry' });
    expect(classifySaveFailure(problem(500, 'internal'), 'x')).toEqual({ kind: 'retry' });
    expect(classifySaveFailure(problem(429, 'rate', 7), 'x')).toEqual({ kind: 'retry', afterMs: 7000 });
    expect(classifySaveFailure(problem(409, 'quiz.attempt_closed'), 'x')).toEqual({ kind: 'closed' });
    expect(classifySaveFailure(problem(404, 'quiz.attempt_not_found'), 'x')).toEqual({ kind: 'closed' });
    expect(classifySaveFailure(problem(400, 'quiz.answer_invalid'), 'x')).toEqual({ kind: 'rejected', message: "The API's sentence." });
  });
});

describe('saving a running attempt', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function setup(answers: ((request: SaveRequest) => Promise<void>)[] = []) {
    const sent: SaveRequest[] = [];
    const statuses: SaveStatus[] = [];
    let op = 0;
    const closed = vi.fn();
    const autosave = new Autosave({
      send: async (request) => {
        sent.push(structuredClone(request));
        await answers.shift()?.(request);
        return { saved: request.answers.length, replayed: false, serverTime: '2026-03-01T08:00:00Z' };
      },
      classify: (error) => error as SaveFailure,
      newOpId: () => `op-${++op}`,
      onStatus: (status) => statuses.push(status),
      onSaved: () => undefined,
      onClosed: closed,
    });
    return { autosave, sent, statuses, closed };
  }
  const fail = (failure: SaveFailure) => () => Promise.reject(failure);

  it('sends the newest answer of each question after a pause', async () => {
    const { autosave, sent, statuses } = setup();
    autosave.set({ questionId: 'q1', answer: { text: 'a' } });
    autosave.set({ questionId: 'q1', answer: { text: 'ab' } });
    autosave.set({ questionId: 'q2' });
    expect(sent).toHaveLength(0);
    expect(autosave.unsaved()).toBe(true);
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent).toEqual([{ clientOpId: 'op-1', answers: [{ questionId: 'q1', answer: { text: 'ab' } }, { questionId: 'q2' }] }]);
    expect(statuses.at(-1)).toBe('saved');
    expect(autosave.unsaved()).toBe(false);
  });

  it('repeats the same request with the same clientOpId before anything newer', async () => {
    const { autosave, sent } = setup([fail({ kind: 'retry' })]);
    autosave.set({ questionId: 'q1', answer: { value: true } });
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    autosave.set({ questionId: 'q1', answer: { value: false } });
    await vi.advanceTimersByTimeAsync(RETRY_BASE_MS);
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent.map((r) => [r.clientOpId, r.answers[0]!.answer])).toEqual([
      ['op-1', { value: true }],
      ['op-1', { value: true }],
      ['op-2', { value: false }],
    ]);
  });

  it('waits as long as a rate limit asks', async () => {
    const { autosave, sent } = setup([fail({ kind: 'retry', afterMs: 9000 })]);
    autosave.set({ questionId: 'q1', answer: { value: true } });
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    await vi.advanceTimersByTimeAsync(8999);
    expect(sent).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(sent).toHaveLength(2);
  });

  it('keeps one request in the air at a time and flushes everything', async () => {
    let release: () => void = () => undefined;
    const { autosave, sent } = setup([() => new Promise<void>((resolve) => (release = resolve))]);
    autosave.set({ questionId: 'q1', answer: { value: true } });
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    autosave.set({ questionId: 'q2', answer: { value: true } });
    const done = autosave.flush();
    await vi.advanceTimersByTimeAsync(0);
    expect(sent).toHaveLength(1);
    release();
    await expect(done).resolves.toBe(true);
    expect(sent.map((r) => r.answers[0]!.questionId)).toEqual(['q1', 'q2']);
  });

  it('stops for good when the attempt is closed', async () => {
    const { autosave, sent, closed, statuses } = setup([fail({ kind: 'closed' })]);
    autosave.set({ questionId: 'q1', answer: { value: true } });
    await expect(autosave.flush()).resolves.toBe(false);
    autosave.set({ questionId: 'q2', answer: { value: true } });
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sent).toHaveLength(1);
    expect(closed).toHaveBeenCalledOnce();
    expect(statuses.at(-1)).toBe('closed');
    expect(autosave.unsaved()).toBe(false);
  });

  it('keeps refused answers without hammering the API, and says it could not save them', async () => {
    const { autosave, sent, statuses } = setup([fail({ kind: 'rejected', message: 'no' })]);
    autosave.set({ questionId: 'q1', answer: { value: true } });
    await expect(autosave.flush()).resolves.toBe(false);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sent).toHaveLength(1);
    expect(statuses.at(-1)).toBe('failed');
    expect(autosave.unsaved()).toBe(true);
  });

  it('sends what waits when the screen goes away and keeps no timer', async () => {
    const { autosave, sent } = setup();
    autosave.set({ questionId: 'q1', answer: { value: true } });
    autosave.suspend();
    await vi.advanceTimersByTimeAsync(0);
    expect(sent).toHaveLength(1);
    expect(vi.getTimerCount()).toBe(0);
    autosave.resume();
    expect(vi.getTimerCount()).toBe(0);
  });
});
