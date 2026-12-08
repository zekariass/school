import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { SIGNAL_BATCH, SIGNAL_DELAY_MS, SIGNAL_QUEUE_CAP, SIGNAL_RETRY_MS, SignalOutbox, connectionSignal, focusSignal } from './signals';
import type { ExamSignalEntry } from './types';

describe('what the exam screen notices', () => {
  it('says focus lost when the app leaves the front and returned when it is back, and nothing for a change behind', () => {
    expect(focusSignal('active', 'inactive')).toBe('FOCUS_LOST');
    expect(focusSignal('active', 'background')).toBe('FOCUS_LOST');
    expect(focusSignal('inactive', 'active')).toBe('FOCUS_RETURNED');
    expect(focusSignal('background', 'active')).toBe('FOCUS_RETURNED');
    expect(focusSignal('inactive', 'background')).toBeNull();
    expect(focusSignal('active', 'active')).toBeNull();
  });

  it('says offline and reconnected', () => {
    expect([connectionSignal(false), connectionSignal(true)]).toEqual(['OFFLINE', 'RECONNECTED']);
  });
});

describe('reporting signals', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  function setup(failures: ('retry' | 'drop' | null)[] = []) {
    const sent: ExamSignalEntry[][] = [];
    let tick = 0;
    const outbox = new SignalOutbox({
      send: async (batch) => {
        const failure = failures.shift();
        if (failure) throw failure;
        sent.push(structuredClone(batch));
      },
      classify: (error) => error as 'retry' | 'drop',
      now: () => `T${++tick}`,
    });
    return { outbox, sent };
  }

  it('sends what it noticed after a short pause, with the time it was noticed', async () => {
    const { outbox, sent } = setup();
    outbox.note('FOCUS_LOST');
    outbox.note('FOCUS_RETURNED');
    await vi.advanceTimersByTimeAsync(SIGNAL_DELAY_MS);
    expect(sent).toEqual([
      [
        { type: 'FOCUS_LOST', clientTime: 'T1' },
        { type: 'FOCUS_RETURNED', clientTime: 'T2' },
      ],
    ]);
    expect(outbox.pending()).toBe(0);
  });

  it('counts the same signal twice in a row once', () => {
    const { outbox } = setup();
    outbox.note('OFFLINE');
    outbox.note('OFFLINE');
    outbox.note('RECONNECTED');
    expect(outbox.pending()).toBe(2);
  });

  it('keeps what it could not send, in memory, and sends it later in the same order', async () => {
    const { outbox, sent } = setup(['retry']);
    outbox.note('OFFLINE');
    await vi.advanceTimersByTimeAsync(SIGNAL_DELAY_MS);
    expect(sent).toHaveLength(0);
    outbox.note('RECONNECTED');
    await outbox.flush();
    expect(sent.flat().map((signal) => signal.type)).toEqual(['OFFLINE', 'RECONNECTED']);
  });

  it('tries again by itself after a failure', async () => {
    const { outbox, sent } = setup(['retry']);
    outbox.note('FOCUS_LOST');
    await vi.advanceTimersByTimeAsync(SIGNAL_DELAY_MS);
    await vi.advanceTimersByTimeAsync(SIGNAL_RETRY_MS);
    expect(sent).toHaveLength(1);
  });

  it('drops them when no retry can help (the attempt is over)', async () => {
    const { outbox, sent } = setup(['drop']);
    outbox.note('FOCUS_LOST');
    await outbox.flush();
    expect(outbox.pending()).toBe(0);
    await vi.advanceTimersByTimeAsync(SIGNAL_RETRY_MS * 2);
    expect(sent).toHaveLength(0);
  });

  it('sends at most the API batch at a time and keeps a bounded queue', async () => {
    const { outbox, sent } = setup();
    for (let index = 0; index < SIGNAL_BATCH + 10; index += 1) {
      outbox.note(index % 2 === 0 ? 'FOCUS_LOST' : 'FOCUS_RETURNED');
    }
    await outbox.flush();
    expect(sent.map((batch) => batch.length)).toEqual([SIGNAL_BATCH, 10]);
    for (let index = 0; index < SIGNAL_QUEUE_CAP + 20; index += 1) outbox.note(index % 2 === 0 ? 'OFFLINE' : 'RECONNECTED');
    expect(outbox.pending()).toBe(SIGNAL_QUEUE_CAP);
  });

  it('does one last send when the screen goes and nothing after it', async () => {
    const { outbox, sent } = setup();
    outbox.note('FOCUS_LOST');
    await outbox.stop();
    expect(sent).toHaveLength(1);
    outbox.note('FOCUS_RETURNED');
    expect(outbox.pending()).toBe(0);
  });
});
