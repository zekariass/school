/**
 * The countdown of an attempt, from the server's values only: `serverTime` and `deadlineAt` of the last answer, plus the time
 * that passed on the monotonic clock since it arrived. The device's date and time are never read. Pure.
 */
export interface ServerClock {
  /** The server's time, in milliseconds, when `at` was read. */
  server: number;
  /** The monotonic clock (`performance.now()`) when that answer arrived. */
  at: number;
  /** The last moment an answer is accepted, or `null` when there is none. */
  deadline: number | null;
}

export function clockFrom(value: { serverTime: string; deadlineAt?: string }, receivedAt: number): ServerClock {
  return { server: Date.parse(value.serverTime), at: receivedAt, deadline: value.deadlineAt ? Date.parse(value.deadlineAt) : null };
}

/** The answer that arrived last wins (a refetched attempt and a save both bring the server's clock). */
export const newerClock = (a: ServerClock, b: ServerClock): ServerClock => (b.at >= a.at ? b : a);

/**
 * The clock after a later answer `next`: its deadline stands (extra time, an earlier closing), but the server's time as estimated
 * only moves forward, because an answer that was slow to arrive carries a time that is already past.
 */
export const advanceClock = (previous: ServerClock, next: ServerClock): ServerClock => ({
  ...next,
  server: Math.max(next.server, previous.server + (next.at - previous.at)),
});

/** Milliseconds left (never below zero), or `null` without a deadline. */
export function remainingMs(clock: ServerClock, now: number): number | null {
  if (clock.deadline === null) return null;
  return Math.max(0, clock.deadline - (clock.server + (now - clock.at)));
}

/** '1:05:09', '12:03', '0:07': whole seconds, rounded up so that 0 means no time at all. */
export function formatRemaining(ms: number): string {
  const total = Math.ceil(ms / 1000);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const two = (n: number) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${two(m)}:${two(s)}` : `${m}:${two(s)}`;
}

export type TimeWarning = 'five' | 'one' | 'up' | null;

/** What a screen reader should hear now (it is announced once, when the value changes). */
export function warningFor(ms: number | null): TimeWarning {
  if (ms === null) return null;
  if (ms <= 0) return 'up';
  if (ms <= 60_000) return 'one';
  if (ms <= 5 * 60_000) return 'five';
  return null;
}
