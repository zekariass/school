import { describe, expect, it } from 'vitest';

import {
  CLOCK_SKEW_WARN_MS,
  REFRESH_WHEN_LEFT_MS,
  WARN_WHEN_LEFT_MS,
  clockIsOff,
  codeHealth,
  countdownOf,
  coverageLeftMs,
  currentWindow,
  mergeBank,
  needsRefresh,
  toBank,
} from './codes';

const SESSION = '11111111-1111-4111-8111-111111111111';
const T0 = Date.UTC(2026, 11, 1, 8, 0, 0);

/** `count` windows of `seconds` from `start`, like the API's answer. */
function answer(start: number, count: number, seconds = 30, serverTime = start + 5_000) {
  return {
    sessionId: SESSION,
    serverTime: new Date(serverTime).toISOString(),
    rotationSeconds: seconds,
    codes: Array.from({ length: count }, (_, index) => ({
      code: `code-${start}-${index}`.padEnd(22, 'x'),
      payload: `${SESSION}.code-${start}-${index}`.padEnd(59, 'x'),
      startsAt: new Date(start + index * seconds * 1000).toISOString(),
      endsAt: new Date(start + (index + 1) * seconds * 1000).toISOString(),
    })),
  };
}

describe('toBank', () => {
  it('reads the windows sorted by start and the clock offset of the answer', () => {
    const shuffled = answer(T0, 4);
    shuffled.codes.reverse();
    const bank = toBank(shuffled, T0 + 5_000)!;
    expect(bank.windows.map((window) => window.startsMs)).toEqual([T0, T0 + 30_000, T0 + 60_000, T0 + 90_000]);
    expect(bank.offsetMs).toBe(0);
    expect(bank.rotationSeconds).toBe(30);
  });

  it('is null for an answer with no usable window or no server time', () => {
    expect(toBank({ ...answer(T0, 0) }, T0)).toBeNull();
    expect(toBank({ ...answer(T0, 2), serverTime: 'not a time' }, T0)).toBeNull();
    const broken = answer(T0, 1);
    broken.codes[0]!.endsAt = broken.codes[0]!.startsAt;
    expect(toBank(broken, T0)).toBeNull();
  });
});

describe('currentWindow (the code follows the server clock, not the phone)', () => {
  it('picks the window that covers server time', () => {
    const bank = toBank(answer(T0, 20), T0 + 5_000)!;
    expect(currentWindow(bank, T0 + 5_000)!.startsMs).toBe(T0);
    expect(currentWindow(bank, T0 + 29_999)!.startsMs).toBe(T0);
    expect(currentWindow(bank, T0 + 30_000)!.startsMs).toBe(T0 + 30_000);
    expect(currentWindow(bank, T0 + 9 * 60_000 + 59_000)!.startsMs).toBe(T0 + 19 * 30_000);
  });

  it('is null before the first window, and after the last one (the codes ran out)', () => {
    const bank = toBank(answer(T0, 2), T0 + 5_000)!;
    expect(currentWindow(bank, T0 - 1)).toBeNull();
    expect(currentWindow(bank, T0 + 60_000)).toBeNull();
  });

  it('corrects a phone clock that is behind or ahead by the offset of the answer', () => {
    // The phone thinks it is 3 minutes later than the server.
    const ahead = toBank(answer(T0, 20, 30, T0 + 5_000), T0 + 5_000 + 180_000)!;
    expect(ahead.offsetMs).toBe(-180_000);
    expect(currentWindow(ahead, T0 + 5_000 + 180_000)!.startsMs).toBe(T0);
    // And 3 minutes earlier.
    const behind = toBank(answer(T0, 20, 30, T0 + 5_000), T0 + 5_000 - 180_000)!;
    expect(currentWindow(behind, T0 + 65_000 - 180_000)!.startsMs).toBe(T0 + 60_000);
    expect(clockIsOff(behind)).toBe(true);
    expect(clockIsOff(toBank(answer(T0, 2), T0 + 5_000 + CLOCK_SKEW_WARN_MS - 1)!)).toBe(false);
  });
});

describe('countdown', () => {
  it('counts whole seconds down to the change and never shows 0', () => {
    const bank = toBank(answer(T0, 4), T0 + 5_000)!;
    const window = currentWindow(bank, T0 + 5_000)!;
    expect(countdownOf(window, bank, T0 + 5_000)).toEqual({ seconds: 25, fraction: 25_000 / 30_000 });
    expect(countdownOf(window, bank, T0 + 29_500).seconds).toBe(1);
    expect(countdownOf(window, bank, T0 + 29_999).seconds).toBe(1);
  });
});

describe('the offline horizon', () => {
  it('covers the last window and says when to ask again, warn and give up', () => {
    const bank = toBank(answer(T0, 20), T0 + 5_000)!; // 10 minutes
    expect(coverageLeftMs(bank, T0 + 5_000)).toBe(10 * 60_000 - 5_000);
    expect(codeHealth(bank, T0 + 5_000)).toBe('ok');
    expect(needsRefresh(bank, T0 + 5_000)).toBe(false);
    // Less than five minutes left: ask for more (when online).
    const later = T0 + 10 * 60_000 - REFRESH_WHEN_LEFT_MS + 1_000;
    expect(needsRefresh(bank, later)).toBe(true);
    expect(codeHealth(bank, later)).toBe('ok');
    // Less than two minutes left: the display warns.
    expect(codeHealth(bank, T0 + 10 * 60_000 - WARN_WHEN_LEFT_MS + 1_000)).toBe('running-low');
    // Nothing left: ended.
    expect(codeHealth(bank, T0 + 10 * 60_000)).toBe('ended');
    expect(currentWindow(bank, T0 + 10 * 60_000)).toBeNull();
    expect(needsRefresh(bank, T0 + 10 * 60_000)).toBe(true);
  });

  it('needs a first fetch when there is no bank at all', () => {
    expect(needsRefresh(null, T0)).toBe(true);
    expect(codeHealth(null, T0)).toBe('ended');
  });
});

describe('mergeBank', () => {
  it('adds later windows, drops windows that are over and takes the newer clock offset', () => {
    const first = toBank(answer(T0, 20), T0 + 5_000)!; // to T0 + 10 min
    const now = T0 + 6 * 60_000;
    const second = toBank(answer(T0 + 6 * 60_000, 20, 30, now + 5_000), now + 5_000)!; // to T0 + 16 min
    const merged = mergeBank(first, second, now + 5_000);
    expect(merged.windows[0]!.endsMs).toBeGreaterThan(now);
    expect(merged.windows[merged.windows.length - 1]!.endsMs).toBe(T0 + 16 * 60_000);
    // Windows are unique by start.
    expect(new Set(merged.windows.map((window) => window.startsMs)).size).toBe(merged.windows.length);
    expect(merged.offsetMs).toBe(second.offsetMs);
  });

  it('starts over for another session', () => {
    const first = toBank(answer(T0, 2), T0)!;
    const other = { ...toBank(answer(T0, 2), T0)!, sessionId: '22222222-2222-4222-8222-222222222222' };
    expect(mergeBank(first, other, T0)).toBe(other);
  });
});
