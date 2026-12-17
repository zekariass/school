import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { DEADLINE_MARGIN_MS, MAX_CATCH_UPS, MIN_RETRY_MS, REQUEST_LIMIT_MS, RETRY_BASE_MS, RETRY_MAX_MS, SAVE_DELAY_MS, SequencedAutosave, type SaveFailure, type SaveStatus, type SequencedRequest } from './autosave';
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
    const changed = vi.fn();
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
      onAttemptChanged: changed,
      read: async (ids) => new Map(ids.map((id) => [id, undefined])),
      onChecked: () => undefined,
    });
    // As on the screen: a question's page was read before anything could be typed.
    autosave.noteRead(['q1', 'q2'], []);
    return { autosave, sent, statuses, closed, device, changed, saved };
  }

  const ok = (request: SequencedRequest): ExamSaved => ({ saved: request.answers.length, replayed: false, lastSequence: request.sequence, serverTime: '2026-03-01T08:00:00Z' });

  it('ends for good when the attempt is no longer the one of this screen: nothing more is sent', async () => {
    const { autosave, sent, closed, changed } = setup([() => ({ kind: 'changed' })]);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    autosave.set(entry('q2', 'b'));
    expect(await autosave.flush({ now: true })).toBe(false);
    await vi.advanceTimersByTimeAsync(RETRY_MAX_MS);
    expect(sent).toHaveLength(1);
    expect(changed).toHaveBeenCalledOnce();
    expect(closed).not.toHaveBeenCalled();
    expect(autosave.isClosed()).toBe(true);
    expect(autosave.unsaved()).toBe(false);
  });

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

  it('does not believe a replay, even of its own retry: the answers go once more under the next number', async () => {
    const { autosave, sent, statuses } = setup([() => ({ kind: 'retry' }), (request) => replayedAt(request.sequence), ok]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(await autosave.flush({ now: true })).toBe(true);
    expect(sent.map((request) => request.sequence)).toEqual([5, 5, 6]);
    expect(sent[2]!.answers).toEqual([entry('q1', 'a')]);
    expect(statuses.at(-1)).toBe('saved');
  });

  it('does not believe a replay of a first sending either: somebody else used the number', async () => {
    const { autosave, sent } = setup([(request) => replayedAt(request.sequence), ok]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(true);
    expect(sent.map((request) => request.sequence)).toEqual([5, 6]);
  });

  it('gives up for now, keeping the answers, when the numbers stay used', async () => {
    const ahead = (request: SequencedRequest) => replayedAt(request.sequence + 1);
    const { autosave, sent, statuses } = setup([ahead, ahead, ahead, ahead]);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(sent).toHaveLength(MAX_CATCH_UPS + 1);
    expect(statuses.at(-1)).toBe('failed');
    expect(autosave.unsaved()).toBe(true);
  });

  it('sends the same answers again above a sequence the attempt has already passed', async () => {
    const { autosave, sent } = setup([() => replayedAt(9), ok], 4);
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
    expect(await autosave.flush({ now: true })).toBe(false);
    expect(await autosave.flush({ now: true })).toBe(true);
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
    autosave.noteRead(['q1', 'q2'], []);
    autosave.set(entry('q1', 'a'));
    expect(await autosave.flush()).toBe(false);
    expect(device).toHaveBeenCalledOnce();
    expect(statuses.at(-1)).toBe('device');
    autosave.set(entry('q2', 'b'));
    expect(await autosave.flush({ now: true })).toBe(false); // blocked: nothing is sent
    expect(sent).toHaveLength(1);
    const replaced = autosave.reopen(8, new Map([['q1', undefined], ['q2', undefined]]));
    expect(replaced).toEqual([]);
    await vi.advanceTimersByTimeAsync(0);
    expect(sent.map((request) => request.sequence)).toEqual([5, 9]);
    expect(sent[1]!.answers.map((a) => a.questionId).sort()).toEqual(['q1', 'q2']);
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

  it('keeps a pending backoff or Retry-After: coming back to the app or the network does not send earlier', async () => {
    const { autosave, sent } = setup([() => ({ kind: 'retry', afterMs: 20_000 }), ok]);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent).toHaveLength(1);
    autosave.resume(); // back to the front
    expect(await autosave.flush()).toBe(false); // back online
    await vi.advanceTimersByTimeAsync(19_000);
    expect(sent).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(sent).toHaveLength(2);
  });

  it('waits the delay again after the screen was suspended during a backoff', async () => {
    const { autosave, sent } = setup([() => ({ kind: 'retry', afterMs: 10_000 }), ok]);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    autosave.suspend();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sent).toHaveLength(1);
    autosave.resume();
    await vi.advanceTimersByTimeAsync(10_000);
    expect(sent).toHaveLength(2);
  });

  it('sends nothing while held (the student is handing in), and goes on when released', async () => {
    const { autosave, sent } = setup();
    autosave.set(entry('q1', 'a'));
    autosave.hold();
    expect(await autosave.flush({ now: true })).toBe(false);
    autosave.resume();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(sent).toHaveLength(0);
    autosave.release();
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(sent).toHaveLength(1);
  });

  it('says when the exam is gone, which is not the same as time being over', async () => {
    const gone = setup([() => ({ kind: 'closed', unavailable: true })]);
    gone.autosave.set(entry('q1', 'a'));
    await gone.autosave.flush();
    expect(gone.closed).toHaveBeenCalledWith(true);
    const over = setup([() => ({ kind: 'closed' })]);
    over.autosave.set(entry('q1', 'a'));
    await over.autosave.flush();
    expect(over.closed).toHaveBeenCalledWith(false);
  });
});

/** A small model of the API's save: a sequence is applied once, whoever sends it. */
function school(lastSequence = 5) {
  const state = { last: lastSequence, answers: new Map<string, string>() };
  const apply = (request: SequencedRequest): ExamSaved => {
    if (request.sequence <= state.last) return { saved: 0, replayed: true, lastSequence: state.last, serverTime: '2026-12-08T10:00:00Z' };
    for (const answer of request.answers) state.answers.set(answer.questionId, answer.answer!.optionId!);
    state.last = request.sequence;
    return { saved: request.answers.length, replayed: false, lastSequence: state.last, serverTime: '2026-12-08T10:00:00Z' };
  };
  /** What a page read after a new start shows for these questions. */
  const read = (...ids: string[]) => new Map(ids.map((id) => [id, state.answers.has(id) ? { optionId: state.answers.get(id)! } : undefined]));
  return { state, apply, read };
}

type Read = (ids: string[]) => Promise<ReadonlyMap<string, { optionId: string } | undefined>>;

function phone(send: (request: SequencedRequest) => Promise<ExamSaved>, read: Read = async () => new Map(), timeLeftMs?: () => number) {
  const statuses: SaveStatus[] = [];
  const checked = vi.fn();
  const autosave = new SequencedAutosave({
    lastSequence: 5,
    send,
    classify: (error) => (error as { failure: SaveFailure }).failure,
    onStatus: (status) => statuses.push(status),
    onSaved: () => undefined,
    onClosed: () => undefined,
    onDeviceChanged: () => undefined,
    onAttemptChanged: () => undefined,
    read,
    onChecked: checked,
    ...(timeLeftMs ? { timeLeftMs } : {}),
  });
  return { autosave, statuses, checked };
}

const lost = { failure: { kind: 'retry' } as SaveFailure };
const refusedDevice = { failure: { kind: 'device' } as SaveFailure };

describe('two devices', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('(single device off) does not say saved when another device used the number of a lost request', async () => {
    const server = school();
    let reachable = false;
    const { autosave, statuses } = phone(async (request) => {
      if (!reachable) throw lost;
      return server.apply(request);
    }, async (ids) => server.read(...ids));
    autosave.noteRead(['q1'], []);
    autosave.set(entry('q1', 'phone'));
    await autosave.flush(); // number 6 is lost on the way
    server.apply({ sequence: 6, answers: [entry('q2', 'web')] }); // the web uses number 6
    reachable = true;
    expect(await autosave.flush({ now: true })).toBe(true);
    expect(server.state.answers.get('q1')).toBe('phone');
    expect(statuses.at(-1)).toBe('saved');
  });

  /** The phone's save arrives but its reply is lost; the other device takes the attempt over. */
  async function takenOver() {
    const server = school();
    let step = 0;
    const { autosave } = phone(async (request) => {
      step += 1;
      if (step === 1) {
        server.apply(request);
        throw lost;
      }
      if (step === 2) throw refusedDevice;
      return server.apply(request);
    });
    autosave.noteRead?.(['q1', 'q2'], []);
    autosave.set(entry('q1', 'old-from-phone'));
    await autosave.flush();
    await autosave.flush({ now: true });
    return { server, autosave };
  }

  it('does not send an older answer over a newer one when the attempt is taken back', async () => {
    const { server, autosave } = await takenOver();
    server.apply({ sequence: 7, answers: [entry('q1', 'newer-from-tablet')] });
    const replaced = autosave.reopen(server.state.last, server.read('q1'));
    await autosave.flush({ now: true });
    expect(server.state.answers.get('q1')).toBe('newer-from-tablet');
    expect(replaced).toEqual(['q1']);
    expect(autosave.unsaved()).toBe(false);
  });

  it('does send a newer edit when the school still holds only what this phone itself had sent', async () => {
    const { server, autosave } = await takenOver();
    autosave.set(entry('q1', 'changed-on-phone'));
    server.apply({ sequence: 7, answers: [entry('q2', 'tablet')] }); // the other device answered something else
    const replaced = autosave.reopen(server.state.last, server.read('q1'));
    await autosave.flush({ now: true });
    expect(replaced).toEqual([]);
    expect(server.state.answers.get('q1')).toBe('changed-on-phone');
    expect(server.state.answers.get('q2')).toBe('tablet');
  });

  it("drops an answer that was never sent when the school's side changed, and one it cannot look at", async () => {
    const server = school();
    const { autosave } = phone(async (request) => server.apply(request));
    autosave.noteRead(['q1', 'q2', 'q3'], [{ questionId: 'q1', answer: { optionId: 'before' } }]);
    autosave.hold();
    autosave.set(entry('q1', 'phone'));
    autosave.set(entry('q2', 'phone'));
    autosave.set(entry('q3', 'phone'));
    server.state.answers.set('q1', 'tablet');
    const replaced = autosave.reopen(server.state.last, server.read('q1', 'q2')); // q3 could not be read
    await autosave.flush({ now: true });
    expect(replaced.sort()).toEqual(['q1', 'q3']);
    expect(server.state.answers.get('q1')).toBe('tablet');
    expect(server.state.answers.get('q2')).toBe('phone');
    expect(server.state.answers.has('q3')).toBe(false);
  });
});

describe("a number found used: the school's answers are looked at before anything goes again", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  /** The phone's first save arrives and its reply is lost. `read` can be made to fail or hang. */
  function lostReply(timeLeftMs?: () => number) {
    const server = school();
    const sent: SequencedRequest[] = [];
    const reads: string[][] = [];
    const link: { read: 'up' | 'down' | 'hangs' } = { read: 'up' };
    const device = phone(
      async (request) => {
        sent.push(structuredClone(request));
        const reply = server.apply(request);
        if (sent.length === 1) throw lost;
        return reply;
      },
      async (ids) => {
        reads.push(ids);
        if (link.read === 'down') throw lost;
        if (link.read === 'hangs') return new Promise<never>(() => undefined);
        return server.read(...ids);
      },
      timeLeftMs,
    );
    device.autosave.noteRead(['q1', 'q2'], []);
    device.autosave.set(entry('q1', 'old'));
    /** Another device of the same student saves with the next number. */
    const elsewhere = (questionId: string, optionId: string) => server.apply({ sequence: server.state.last + 1, answers: [entry(questionId, optionId)] });
    return { ...device, server, sent, reads, link, elsewhere };
  }

  it('keeps a newer answer given elsewhere after a save whose reply was lost, and says so', async () => {
    const { autosave, server, sent, statuses, checked, elsewhere } = lostReply();
    await autosave.flush();
    elsewhere('q1', 'new');
    expect(await autosave.flush({ now: true })).toBe(true);
    expect(server.state.answers.get('q1')).toBe('new');
    expect(sent.map((request) => request.sequence)).toEqual([6, 6]);
    expect(checked).toHaveBeenCalledExactlyOnceWith(new Map([['q1', { optionId: 'new' }]]), ['q1']);
    expect(statuses.at(-1)).toBe('idle'); // not "saved": the phone's answer is not the one that stands
    expect(autosave.unsaved()).toBe(false);
  });

  it('keeps the answer given elsewhere over a still newer one typed here, and sends the rest', async () => {
    const { autosave, server, sent, checked, elsewhere } = lostReply();
    await autosave.flush();
    elsewhere('q1', 'new');
    autosave.set(entry('q1', 'typed-since'));
    autosave.set(entry('q2', 'phone'));
    expect(await autosave.flush({ now: true })).toBe(true);
    expect(server.state.answers.get('q1')).toBe('new');
    expect(server.state.answers.get('q2')).toBe('phone');
    expect(sent.at(-1)!.answers).toEqual([entry('q2', 'phone')]);
    expect(checked.mock.calls[0]![1]).toEqual(['q1']);
  });

  it('recognises its own lost save as saved without sending it again', async () => {
    const { autosave, server, sent, statuses, checked, elsewhere } = lostReply();
    await autosave.flush();
    elsewhere('q2', 'web');
    expect(await autosave.flush({ now: true })).toBe(true);
    expect(sent.map((request) => request.sequence)).toEqual([6, 6]);
    expect(server.state.answers.get('q1')).toBe('old');
    expect(checked.mock.calls[0]![1]).toEqual([]);
    expect(statuses.at(-1)).toBe('saved');
  });

  it('saves a newer edit over its own lost save', async () => {
    const { autosave, server, sent, statuses } = lostReply();
    await autosave.flush();
    autosave.set(entry('q1', 'changed'));
    expect(await autosave.flush({ now: true })).toBe(true);
    expect(sent.map((request) => request.sequence)).toEqual([6, 6, 7]);
    expect(server.state.answers.get('q1')).toBe('changed');
    expect(statuses.at(-1)).toBe('saved');
  });

  it('reads a question answered while the look was on its way before sending it', async () => {
    const server = school();
    server.state.last = 6;
    const reads: string[][] = [];
    const sent: SequencedRequest[] = [];
    const { autosave } = phone(
      async (request) => {
        sent.push(structuredClone(request));
        return server.apply(request);
      },
      async (ids) => {
        reads.push(ids);
        if (reads.length === 1) {
          autosave.set(entry('q2', 'phone'));
          server.state.answers.set('q2', 'web');
        }
        return server.read(...ids);
      },
    );
    autosave.noteRead(['q1', 'q2'], []);
    autosave.set(entry('q1', 'phone'));
    expect(await autosave.flush()).toBe(true);
    expect(reads).toEqual([['q1'], ['q2']]);
    expect(sent.at(-1)!.answers).toEqual([entry('q1', 'phone')]);
    expect(server.state.answers.get('q2')).toBe('web');
  });

  it('sends nothing and says nothing is saved while the look fails, then looks again', async () => {
    const { autosave, server, sent, reads, link, statuses, checked, elsewhere } = lostReply();
    await autosave.flush();
    elsewhere('q1', 'new');
    link.read = 'down';
    expect(await autosave.flush({ now: true })).toBe(false);
    expect(statuses.at(-1)).toBe('retrying');
    autosave.set(entry('q2', 'phone')); // typing does not cut the pending retry short
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS);
    expect(reads).toHaveLength(1);
    expect(await autosave.flush({ now: true })).toBe(false);
    expect(sent).toHaveLength(2);
    expect(statuses).not.toContain('saved');
    expect(checked).not.toHaveBeenCalled();
    expect(autosave.unsavedQuestionIds().sort()).toEqual(['q1', 'q2']);
    link.read = 'up';
    await vi.advanceTimersByTimeAsync(RETRY_MAX_MS);
    expect(server.state.answers.get('q1')).toBe('new');
    expect(server.state.answers.get('q2')).toBe('phone');
  });

  it('gives up on a look that hangs before the deadline', async () => {
    const deadline = Date.now() + 8_000;
    const { autosave, sent, link, statuses } = lostReply(() => Math.max(0, deadline - Date.now()));
    await autosave.flush();
    link.read = 'hangs';
    let result: boolean | undefined;
    void autosave.flush({ now: true }).then((value) => (result = value));
    await vi.advanceTimersByTimeAsync(8_000 - DEADLINE_MARGIN_MS);
    expect(result).toBe(false);
    expect(statuses).toContain('retrying');
    expect(sent).toHaveLength(2);
    autosave.discard();
  });

  it('gives up on a look that hangs when the deadline is far, too', async () => {
    const { autosave, link, statuses } = lostReply();
    await autosave.flush();
    link.read = 'hangs';
    void autosave.flush({ now: true });
    await vi.advanceTimersByTimeAsync(REQUEST_LIMIT_MS);
    expect(statuses.at(-1)).toBe('retrying');
    autosave.discard();
  });
});

describe('a retry pending when the time ends', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  const GRACE_MS = 10_000;

  /** Offline until two seconds after the deadline; the API takes answers until the deadline plus its grace. */
  function exam(deadlineInMs: number) {
    const deadline = Date.now() + deadlineInMs;
    const server = school();
    const link = { up: false };
    const sentAt: number[] = [];
    const autosave = new SequencedAutosave({
      lastSequence: 5,
      send: async (request) => {
        sentAt.push(Date.now() - deadline);
        if (!link.up) throw lost;
        if (Date.now() > deadline + GRACE_MS) throw { failure: { kind: 'closed' } as SaveFailure };
        return server.apply(request);
      },
      // A long wait, as after several failures or a Retry-After.
      classify: (error) => {
        const { failure } = error as { failure: SaveFailure };
        return failure.kind === 'retry' ? { kind: 'retry', afterMs: 30_000 } : failure;
      },
      onStatus: () => undefined,
      onSaved: () => undefined,
      onClosed: () => undefined,
      onDeviceChanged: () => undefined,
      onAttemptChanged: () => undefined,
      read: async (ids) => server.read(...ids),
      onChecked: () => undefined,
      timeLeftMs: () => Math.max(0, deadline - Date.now()),
    });
    return { autosave, server, link, sentAt };
  }

  it('is not waited out past the grace: a connection back just after the deadline still saves', async () => {
    const { autosave, server, link } = exam(10_000);
    autosave.set(entry('q1', 'last'));
    await vi.advanceTimersByTimeAsync(12_000); // the deadline has passed by two seconds
    link.up = true;
    await autosave.flush(); // what coming back to the network did
    await vi.advanceTimersByTimeAsync(GRACE_MS - 2_000);
    expect(server.state.answers.get('q1')).toBe('last');
  });

  it('goes out a margin before the deadline, so that it counts even without any grace, and in full when the deadline is far', async () => {
    const near = exam(10_000);
    near.autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS); // fails, 30 seconds asked for
    near.link.up = true;
    await vi.advanceTimersByTimeAsync(10_000 - SAVE_DELAY_MS);
    expect(near.sentAt.at(-1)).toBe(-DEADLINE_MARGIN_MS);
    expect(near.server.state.answers.get('q1')).toBe('a');
    near.autosave.discard();

    const far = exam(600_000);
    far.autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS + 29_000);
    expect(far.sentAt).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(far.sentAt).toHaveLength(2);
    far.autosave.discard();
  });

  it('is cut again when it is armed anew nearer the end', async () => {
    const { autosave, sentAt } = exam(60_000);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(SAVE_DELAY_MS); // fails, 30 seconds pending
    autosave.suspend();
    await vi.advanceTimersByTimeAsync(55_000);
    autosave.resume();
    await vi.advanceTimersByTimeAsync(60_000 - SAVE_DELAY_MS - 55_000 - DEADLINE_MARGIN_MS);
    expect(sentAt).toHaveLength(2);
    expect(sentAt.at(-1)).toBe(-DEADLINE_MARGIN_MS);
    autosave.discard();
  });

  it('is not repeated in a tight loop around the deadline', async () => {
    const { autosave, sentAt } = exam(10_000);
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(20_000);
    const gaps = sentAt.slice(1).map((at, index) => at - sentAt[index]!);
    expect(Math.min(...gaps)).toBeGreaterThanOrEqual(MIN_RETRY_MS);
    expect(sentAt.length).toBeLessThan(12);
    autosave.discard();
  });

  it('is not pushed past the deadline by a save that gets no answer', async () => {
    const deadline = Date.now() + 10_000;
    const sentAt: number[] = [];
    const { autosave } = phone(
      (request) => {
        sentAt.push(Date.now() - deadline);
        return sentAt.length === 1 ? new Promise<never>(() => undefined) : Promise.resolve(school().apply(request));
      },
      undefined,
      () => Math.max(0, deadline - Date.now()),
    );
    autosave.set(entry('q1', 'a'));
    await vi.advanceTimersByTimeAsync(10_000);
    expect(sentAt).toHaveLength(2);
    expect(sentAt[1]).toBeLessThanOrEqual(-MIN_RETRY_MS);
    expect(autosave.unsaved()).toBe(false);
  });
});
