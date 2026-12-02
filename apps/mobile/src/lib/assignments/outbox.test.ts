import { describe, expect, it } from 'vitest';

import {
  HandInOutbox,
  lineOf,
  mediaIdsOf,
  pendingPhotos,
  type HandInEntry,
  type OutboxScheduler,
  type OutboxTransport,
  type PhotoDraft,
  type ReleaseReason,
  type SendHooks,
  type SendOutcome,
} from './outbox';
import type { Submission } from './types';

/** A manual clock and timers: time only moves when the test says so. */
class Harness {
  time = 1_000_000;
  private timers: { at: number; fn: () => void; id: number; live: boolean }[] = [];
  private nextTimer = 1;
  readonly scheduler: OutboxScheduler = {
    set: (fn, ms) => {
      const timer = { at: this.time + ms, fn, id: this.nextTimer++, live: true };
      this.timers.push(timer);
      return timer.id;
    },
    clear: (handle) => {
      for (const timer of this.timers) if (timer.id === handle) timer.live = false;
    },
  };
  advance(ms: number) {
    const until = this.time + ms;
    for (;;) {
      const due = this.timers.filter((timer) => timer.live && timer.at <= until).sort((a, b) => a.at - b.at)[0];
      if (!due) break;
      due.live = false;
      this.time = due.at;
      due.fn();
    }
    this.time = until;
  }
}

const flush = () => new Promise<void>((resolve) => setTimeout(resolve, 0));

const attempt = (id = 'sub1'): Submission => ({ id, assignmentId: 'a1', studentId: 's1', status: 'SUBMITTED', files: [], capabilities: {}, createdAt: '2026-12-02T10:00:00Z' }) as Submission;

const photo = (key: string): PhotoDraft => ({ key, uri: `file:///cache/${key}.jpg`, fileName: `${key}.jpg`, sizeBytes: 1000 });

type Step = SendOutcome | Error | ((entry: HandInEntry, hooks: SendHooks) => SendOutcome | Promise<SendOutcome>);

function setup(steps: Step[], options: { maxAutoRetryMs?: number } = {}) {
  const harness = new Harness();
  const calls: HandInEntry[] = [];
  const sent: HandInEntry[] = [];
  const released: { clientOpId: string; reason: ReleaseReason; photos: number }[] = [];
  const transport: OutboxTransport = {
    async send(entry, hooks) {
      calls.push(entry);
      const step = steps[Math.min(calls.length - 1, steps.length - 1)]!;
      if (step instanceof Error) throw step;
      return typeof step === 'function' ? step(entry, hooks) : step;
    },
  };
  const outbox = new HandInOutbox({
    transport,
    now: () => harness.time,
    scheduler: harness.scheduler,
    random: () => 0.5,
    onSent: (entry) => sent.push(entry),
    onRelease: (entry, reason) => released.push({ clientOpId: entry.clientOpId, reason, photos: entry.photos.length }),
    ...options,
  });
  return { outbox, harness, calls, sent, released };
}

const input = { clientOpId: 'op1', schoolId: 'sc1', assignmentId: 'a1', text: 'My answer' } as const;

describe('a hand-in that goes through', () => {
  it('is sent at once, answered, removed after one tick, and its pictures are released', async () => {
    const { outbox, harness, calls, sent, released } = setup([{ kind: 'sent', result: attempt() }]);
    outbox.enqueue({ ...input, photos: [photo('p1')] });
    await flush();
    expect(calls).toHaveLength(1);
    expect(calls[0]!.clientOpId).toBe('op1');
    expect(outbox.getSnapshot()[0]!.status).toBe('sent');
    expect(sent).toHaveLength(1);
    harness.advance(1);
    expect(outbox.getSnapshot()).toHaveLength(0);
    expect(released).toEqual([{ clientOpId: 'op1', reason: 'sent', photos: 1 }]);
    expect(outbox.hasUnsent()).toBe(false);
  });

  it('keeps one live hand-in per line: a second press returns the first', async () => {
    const { outbox, calls } = setup([new Error('offline')]);
    const first = outbox.enqueue(input);
    const second = outbox.enqueue({ ...input, clientOpId: 'op2', text: 'changed' });
    await flush();
    expect(second.clientOpId).toBe(first.clientOpId);
    expect(calls).toHaveLength(1);
  });

  it('keeps separate lines for a student and for a guardian helping a child', async () => {
    const { outbox } = setup([{ kind: 'retry' }]);
    outbox.enqueue(input);
    outbox.enqueue({ ...input, clientOpId: 'op2', studentId: 'child1' });
    await flush();
    expect(outbox.getSnapshot().map((entry) => lineOf(entry.assignmentId, entry.studentId))).toEqual(['a1:self', 'a1:child1']);
  });
});

describe('offline: the same hand-in is repeated with the same clientOpId', () => {
  it('waits with backoff after no answer, then sends again when kicked, with the same id', async () => {
    const { outbox, calls } = setup([{ kind: 'retry' }, { kind: 'sent', result: attempt() }]);
    outbox.enqueue(input);
    await flush();
    const waiting = outbox.getSnapshot()[0]!;
    expect(waiting.status).toBe('waiting');
    expect(waiting.nextAttemptAt).toBeGreaterThan(1_000_000);
    expect(outbox.hasUnsent()).toBe(true);
    outbox.kick();
    await flush();
    expect(calls.map((call) => call.clientOpId)).toEqual(['op1', 'op1']);
    expect(outbox.getSnapshot()[0]!.status).toBe('sent');
  });

  it('retries by itself when the timer is due', async () => {
    const { outbox, harness, calls } = setup([{ kind: 'retry' }, { kind: 'sent', result: attempt() }]);
    outbox.enqueue(input);
    await flush();
    harness.advance(61_000);
    await flush();
    expect(calls).toHaveLength(2);
    expect(outbox.getSnapshot()[0]!.status).toBe('sent');
  });

  it('honours Retry-After', async () => {
    const { outbox } = setup([{ kind: 'retry', retryAfterMs: 120_000 }]);
    outbox.enqueue(input);
    await flush();
    expect(outbox.getSnapshot()[0]!.nextAttemptAt! - 1_000_000).toBeGreaterThanOrEqual(120_000);
  });

  it('treats an exception of the transport as no answer', async () => {
    const { outbox } = setup([new Error('boom')]);
    outbox.enqueue(input);
    await flush();
    expect(outbox.getSnapshot()[0]!.status).toBe('waiting');
  });

  it('gives up the automatic retries after the maximum age; a tap tries again', async () => {
    const { outbox, harness, calls } = setup([{ kind: 'retry' }, { kind: 'retry' }, { kind: 'sent', result: attempt() }], { maxAutoRetryMs: 60_000 });
    outbox.enqueue(input);
    await flush();
    harness.advance(61_000);
    await flush();
    const entry = outbox.getSnapshot()[0]!;
    expect(entry.status).toBe('failed');
    expect(entry.gaveUp).toBe(true);
    outbox.retryNow('op1');
    await flush();
    expect(calls.map((call) => call.clientOpId)).toEqual(['op1', 'op1', 'op1']);
    expect(outbox.getSnapshot()[0]!.status).toBe('sent');
  });
});

describe('the server judges: a final answer is kept and shown', () => {
  it('stops at a 4xx with the API words and does not resend by itself', async () => {
    const { outbox, harness, calls } = setup([{ kind: 'final', problem: { status: 409, code: 'assignments.past_due', detail: 'The deadline has passed.' } }]);
    outbox.enqueue(input);
    await flush();
    harness.advance(10 * 60_000);
    await flush();
    const entry = outbox.getSnapshot()[0]!;
    expect(entry.status).toBe('failed');
    expect(entry.gaveUp).toBe(false);
    expect(entry.problem?.detail).toBe('The deadline has passed.');
    expect(calls).toHaveLength(1);
  });

  it('lets the person change a failed hand-in: it leaves the outbox and its pictures stay on the device', async () => {
    const { outbox, released } = setup([{ kind: 'final', problem: { status: 409, code: 'assignments.closed' } }]);
    outbox.enqueue({ ...input, photos: [photo('p1')] });
    await flush();
    const taken = outbox.takeForEditing('op1');
    expect(taken?.photos).toHaveLength(1);
    expect(outbox.getSnapshot()).toHaveLength(0);
    expect(released).toEqual([{ clientOpId: 'op1', reason: 'edited', photos: 1 }]);
  });

  it('refuses to take an entry that is on its way', async () => {
    const { outbox } = setup([() => new Promise<SendOutcome>(() => undefined)]);
    outbox.enqueue(input);
    await flush();
    expect(outbox.takeForEditing('op1')).toBeUndefined();
  });
});

describe('pictures are uploaded once', () => {
  it('remembers an upload through a retry and only uploads what is missing', async () => {
    const { outbox, calls } = setup([
      (entry, hooks) => {
        hooks.uploaded('p1', 'm1');
        expect(pendingPhotos(entry).map((p) => p.key)).toEqual(['p1', 'p2']);
        return { kind: 'retry' };
      },
      (entry) => {
        expect(pendingPhotos(entry).map((p) => p.key)).toEqual(['p2']);
        expect(mediaIdsOf({ ...entry, uploaded: { ...entry.uploaded, p2: 'm2' } })).toEqual(['m1', 'm2']);
        return { kind: 'sent', result: attempt() };
      },
    ]);
    outbox.enqueue({ ...input, photos: [photo('p1'), photo('p2')] });
    await flush();
    expect(outbox.getSnapshot()[0]!.uploaded).toEqual({ p1: 'm1' });
    outbox.kick();
    await flush();
    expect(calls).toHaveLength(2);
    expect(outbox.getSnapshot()[0]!.status).toBe('sent');
  });

  it('tells the screen where it is: uploading, checking, sending', async () => {
    const seen: (string | undefined)[] = [];
    const { outbox } = setup([
      async (_entry, hooks) => {
        hooks.stage('uploading');
        hooks.stage('scanning');
        seen.push(outbox.getSnapshot()[0]!.stage);
        hooks.stage('sending');
        seen.push(outbox.getSnapshot()[0]!.stage);
        return { kind: 'retry' };
      },
    ]);
    outbox.enqueue({ ...input, photos: [photo('p1')] });
    await flush();
    expect(seen).toEqual(['scanning', 'sending']);
  });

  it('remembers that a draft started elsewhere was already edited', async () => {
    const { outbox, calls } = setup([
      (_entry, hooks) => {
        hooks.patched();
        return { kind: 'retry' };
      },
      { kind: 'sent', result: attempt() },
    ]);
    outbox.enqueue({ ...input, draftSubmissionId: 'draft1' });
    await flush();
    outbox.kick();
    await flush();
    expect(calls[0]!.patched).toBe(false);
    expect(calls[1]!.patched).toBe(true);
    expect(calls[1]!.draftSubmissionId).toBe('draft1');
  });
});

describe('giving up and signing out', () => {
  it('discards a hand-in: the pictures go and nothing is sent', async () => {
    const { outbox, calls, released } = setup([{ kind: 'retry' }]);
    outbox.enqueue({ ...input, photos: [photo('p1')] });
    await flush();
    outbox.discard('op1');
    outbox.kick();
    await flush();
    expect(calls).toHaveLength(1);
    expect(outbox.getSnapshot()).toHaveLength(0);
    expect(released).toEqual([{ clientOpId: 'op1', reason: 'discarded', photos: 1 }]);
  });

  it('ignores the answer of a request that was on its way when the session ended, and releases the pictures', async () => {
    let finish: (outcome: SendOutcome) => void = () => undefined;
    const { outbox, sent, released } = setup([() => new Promise<SendOutcome>((resolve) => (finish = resolve))]);
    outbox.enqueue({ ...input, photos: [photo('p1'), photo('p2')] });
    await flush();
    outbox.clear();
    finish({ kind: 'sent', result: attempt() });
    await flush();
    expect(sent).toHaveLength(0);
    expect(outbox.getSnapshot()).toHaveLength(0);
    expect(released).toEqual([{ clientOpId: 'op1', reason: 'cleared', photos: 2 }]);
    expect(outbox.hasUnsent()).toBe(false);
  });

  it('notifies subscribers and hands out a stable snapshot until something changes', async () => {
    const { outbox } = setup([{ kind: 'retry' }]);
    let notified = 0;
    const off = outbox.subscribe(() => notified++);
    const before = outbox.getSnapshot();
    expect(outbox.getSnapshot()).toBe(before);
    outbox.enqueue(input);
    await flush();
    expect(notified).toBeGreaterThan(0);
    expect(outbox.getSnapshot()).not.toBe(before);
    off();
  });
});

describe('mediaIdsOf', () => {
  it('lists the kept files first, then the uploaded pictures in order, skipping what is not uploaded', () => {
    expect(mediaIdsOf({ keptMediaIds: ['k1'], photos: [photo('a'), photo('b'), photo('c')], uploaded: { c: 'mc', a: 'ma' } })).toEqual(['k1', 'ma', 'mc']);
  });
});
