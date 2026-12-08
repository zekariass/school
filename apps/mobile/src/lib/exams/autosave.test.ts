import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { MAX_CATCH_UPS, RETRY_BASE_MS, SAVE_DELAY_MS, SequencedAutosave, type SaveFailure, type SaveStatus, type SequencedRequest } from './autosave';
import type { ExamSaved } from './types';

const entry = (questionId: string, optionId?: string) => (optionId ? { questionId, answer: { optionId } } : { questionId });

describe('saving a running exam with a growing sequence', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function setup(replies: ((request: SequencedRequest) => ExamSaved | Promise<ExamSaved> | SaveFailure | Error)[] = [], lastSequence = 4) {
    const sent: SequencedRequest[] = [];
    const statuses: SaveStatus[] = [];
    const closed = vi.fn();
    const device = vi.fn();
    const saved = vi.fn();
    const autosave = new SequencedAutosave({
      lastSequence,
      send: async (request) => {
        sent.push(structuredClone(request));
        const reply = replies.shift();
        const value = reply ? await reply(request) : { saved: request.answers.length, replayed: false, lastSequence: request.sequence, serverTime: '2026-03-01T08:00:00Z' };
        if (value instanceof Error) throw value;
        if ('kind' in value) throw value;
        return value;
      },
      classify: (error) => error as SaveFailure,
      onStatus: (status) => statuses.push(status),
      onSaved: saved,
      onClosed: closed,
      onDeviceChanged: device,
    });
    return { autosave, sent, statuses, closed, device, saved };
  }

  const ok = (request: SequencedRequest): ExamSaved => ({ saved: request.answers.length, replayed: false, lastSequence: request.sequence, serverTime: '2026-03-01T08:00:00Z' });

  it('starts above the sequence the API already applied and counts up with every request', async () => {
    const { autosave, sent } = setup([], 4);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    autosave.set(entry('q2', 'b'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent.map((request) => request.sequence)).toEqual([5, 6]);
  });

  it('sends the newest answer of a question once, after a short pause', async () => {
    const { autosave, sent } = setup();
    autosave.set(entry('q1', 'a'));
    autosave.set(entry('q1', 'b'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS - 1);
    expect(sent).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(1);
    expect(sent).toEqual([{ sequence: 5, answers: [entry('q1', 'b')] }]);
  });

  it('sends a request that got no answer again unchanged with the same sequence, and newer answers after it', async () => {
    const { autosave, sent, statuses } = setup([() => ({ kind: 'retry' }), ok, ok]);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(statuses).toContain('retrying');
    autosave.set(entry('q2', 'b')); // typed while the first waits for its retry
    await vi.advanceTimersByTimeAsync(RETRY_BASE_MS);
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent.map((request) => [request.sequence, request.answers.map((a) => a.questionId)])).toEqual([
      [5, ['q1']],
      [5, ['q1']],
      [6, ['q2']],
    ]);
    expect(autosave.unsaved()).toBe(false);
  });

  const replayedAt = (lastSequence: number): ExamSaved => ({ saved: 0, replayed: true, lastSequence, serverTime: '2026-03-01T08:00:00Z' });

  it('treats a replay of its own retry as saved (the first sending had arrived)', async () => {
    const { autosave, sent, statuses } = setup([() => ({ kind: 'retry' }), (request) => replayedAt(request.sequence)]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(await autosave.flush()).toBe(true);
    expect(statuses.at(-1)).toBe('saved');
    expect(autosave.unsaved()).toBe(false);
    expect(sent.map((request) => request.sequence)).toEqual([5, 5]);
  });

  it('does not believe a replay of a first sending: somebody else used the number, so it goes again above it', async () => {
    const { autosave, sent } = setup([(request) => replayedAt(request.sequence), ok]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(true);
    expect(sent.map((request) => request.sequence)).toEqual([5, 6]);
    expect(sent[1]!.answers).toEqual([entry('q1', 'a')]);
  });

  it('gives up for now, keeping the answers, when the attempt stays ahead', async () => {
    const ahead = (request: SequencedRequest) => replayedAt(request.sequence + 1);
    const { autosave, sent, statuses } = setup([ahead, ahead, ahead, ahead]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(sent).toHaveLength(MAX_CATCH_UPS + 1);
    expect(statuses.at(-1)).toBe('failed');
    expect(autosave.unsaved()).toBe(true);
  });

  it('sends the same answers again above a sequence the attempt has already passed', async () => {
    const { autosave, sent } = setup([(request) => ({ saved: 0, replayed: true, lastSequence: 9, serverTime: 'x' }) as ExamSaved, ok], 4);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    await vi.advanceTimersByTimeAsync(5);
    expect(sent.map((request) => request.sequence)).toEqual([5, 10]);
    expect(sent[1]!.answers).toEqual([entry('q1', 'a')]);
  });

  it('keeps what is waiting in memory while the phone is offline and sends it on a flush', async () => {
    const { autosave, sent } = setup([() => ({ kind: 'retry' }), () => ({ kind: 'retry' }), ok]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(autosave.unsaved()).toBe(true);
    expect(await autosave.flush()).toBe(false);
    expect(await autosave.flush()).toBe(true);
    expect(sent.map((request) => request.sequence)).toEqual([5, 5, 5]);
  });

  it('honours a retry delay from the API', async () => {
    const { autosave, sent } = setup([() => ({ kind: 'retry', afterMs: 7000 })]);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    await vi.advanceTimersByTimeAsync(6999);
    expect(sent).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(sent).toHaveLength(2);
  });

  it('ends when the attempt is over and drops what waited', async () => {
    const { autosave, closed, statuses } = setup([() => ({ kind: 'closed' })]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(closed).toHaveBeenCalledOnce();
    expect(statuses.at(-1)).toBe('closed');
    expect(autosave.unsaved()).toBe(false);
    autosave.set(entry('q2', 'b'));
    expect(autosave.unsaved()).toBe(false);
  });

  it('stops when another device holds the attempt, loses nothing, and goes on from the sequence of a new start', async () => {
    const { autosave, sent, device, statuses } = setup([() => ({ kind: 'device' }), ok], 4);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(device).toHaveBeenCalledOnce();
    expect(statuses.at(-1)).toBe('device');
    autosave.set(entry('q2', 'b'));
    expect(await autosave.flush()).toBe(false); // blocked: nothing is sent
    expect(sent).toHaveLength(1);
    autosave.reopen(8);
    await vi.advanceTimersByTimeAsync(0);
    expect(sent.map((request) => request.sequence)).toEqual([5, 9]);
    expect(sent[1]!.answers.map((a) => a.questionId)).toEqual(['q1']);
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent.at(-1)!.answers.map((a) => a.questionId)).toEqual(['q2']);
  });

  it('names the questions that are not confirmed, and forgets them once the attempt is over', async () => {
    const { autosave, sent } = setup([() => ({ kind: 'retry' })]);
    autosave.set(entry('q1', 'a'));
    await autosave.flush();
    autosave.set(entry('q2', 'b'));
    expect(autosave.unsavedQuestionIds().sort()).toEqual(['q1', 'q2']);
    autosave.discard();
    expect(autosave.unsavedQuestionIds()).toEqual([]);
    expect(autosave.unsaved()).toBe(false);
    await vi.advanceTimersByTimeAsync(RETRY_BASE_MS * 4);
    expect(sent).toHaveLength(1);
  });

  it('keeps the answers of a refused request for the next one, with the same sequence (nothing was applied)', async () => {
    const { autosave, sent, statuses } = setup([() => ({ kind: 'rejected', message: 'Not on this network.' }), ok]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(statuses.at(-1)).toBe('failed');
    expect(await autosave.flush()).toBe(true);
    expect(sent.map((request) => [request.sequence, request.answers.map((a) => a.questionId)])).toEqual([
      [5, ['q1']],
      [5, ['q1']],
    ]);
  });
});
