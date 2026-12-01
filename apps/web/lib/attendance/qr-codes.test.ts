import { describe, expect, it } from "vitest";
import {
  LOW_HORIZON_MS,
  REFRESH_EVERY_MS,
  URGENT_HORIZON_MS,
  clock,
  clockOffsetMs,
  connectivity,
  countdown,
  displayState,
  horizonMs,
  mergeWindows,
  minutesLeft,
  serverNow,
  shouldRefresh,
  toWindows,
  windowAfter,
  windowAt,
  type CodeWindow,
} from "./qr-codes";

const T0 = Date.parse("2026-12-01T08:00:00Z");
const iso = (ms: number) => new Date(ms).toISOString();
/** `count` windows of `seconds` each, from T0 plus `offsetWindows` windows, payloads "sid.c<i>". */
function windows(count: number, seconds = 30, from = 0): CodeWindow[] {
  return Array.from({ length: count }, (_, i) => {
    const startMs = T0 + (from + i) * seconds * 1000;
    return { startMs, endMs: startMs + seconds * 1000, payload: `sid.c${from + i}` };
  });
}
const wire = (ws: CodeWindow[]) => ws.map((w) => ({ startsAt: iso(w.startMs), endsAt: iso(w.endMs), payload: w.payload }));

describe("toWindows", () => {
  it("parses, sorts and keeps one window per start", () => {
    const ws = windows(3);
    const parsed = toWindows([...wire(ws)].reverse().concat(wire([ws[0]!])));
    expect(parsed.map((w) => w.payload)).toEqual(["sid.c0", "sid.c1", "sid.c2"]);
  });

  it("drops unusable instants, empty windows and empty payloads", () => {
    const good = wire(windows(1))[0]!;
    const parsed = toWindows([
      good,
      { startsAt: "nope", endsAt: iso(T0 + 1000), payload: "x" },
      { startsAt: iso(T0 + 5000), endsAt: iso(T0 + 5000), payload: "x" },
      { startsAt: iso(T0 + 9000), endsAt: iso(T0 + 8000), payload: "x" },
      { startsAt: iso(T0 + 60_000), endsAt: iso(T0 + 90_000), payload: "" },
    ]);
    expect(parsed).toHaveLength(1);
  });
});

describe("windowAt and windowAfter", () => {
  const ws = windows(4);
  it("includes the start and excludes the end of a window", () => {
    expect(windowAt(ws, T0)?.payload).toBe("sid.c0");
    expect(windowAt(ws, T0 + 29_999)?.payload).toBe("sid.c0");
    expect(windowAt(ws, T0 + 30_000)?.payload).toBe("sid.c1");
  });
  it("finds nothing before the first or after the last window", () => {
    expect(windowAt(ws, T0 - 1)).toBeNull();
    expect(windowAt(ws, T0 + 4 * 30_000)).toBeNull();
  });
  it("finds the next window", () => {
    expect(windowAfter(ws, T0 + 5000)?.payload).toBe("sid.c1");
    expect(windowAfter(ws, T0 + 3 * 30_000 + 1)).toBeNull();
  });
});

describe("clock skew", () => {
  it("shows the code of the server's time when the device clock is wrong", () => {
    const ws = windows(4);
    // the device is 45 s behind the server
    const offset = clockOffsetMs(iso(T0 + 50_000), T0 + 5_000);
    expect(offset).toBe(45_000);
    expect(windowAt(ws, serverNow(T0 + 5_000, offset))?.payload).toBe("sid.c1");
    // the device is 45 s ahead
    const ahead = clockOffsetMs(iso(T0), T0 + 45_000);
    expect(windowAt(ws, serverNow(T0 + 45_000, ahead))?.payload).toBe("sid.c0");
  });

  it("falls back to no correction when the server time is missing or broken", () => {
    expect(clockOffsetMs(undefined, T0)).toBe(0);
    expect(clockOffsetMs("garbage", T0)).toBe(0);
  });
});

describe("horizon (how long the display runs without a connection)", () => {
  it("adds up unbroken windows from now", () => {
    const ws = windows(20); // 10 minutes
    expect(horizonMs(ws, T0 + 10_000)).toBe(20 * 30_000 - 10_000);
  });
  it("stops at a gap", () => {
    const ws = [...windows(2), ...windows(2, 30, 5)];
    expect(horizonMs(ws, T0)).toBe(60_000);
  });
  it("is zero when no window covers now", () => {
    expect(horizonMs(windows(2), T0 + 10 * 60_000)).toBe(0);
    expect(horizonMs([], T0)).toBe(0);
  });
});

describe("mergeWindows", () => {
  it("keeps held windows, adds new ones and lets the fetched one win", () => {
    const held = windows(4);
    const fresh = [{ ...windows(1, 30, 3)[0]!, payload: "sid.new3" }, ...windows(2, 30, 4)];
    const merged = mergeWindows(held, fresh, T0 + 10_000);
    expect(merged.map((w) => w.payload)).toEqual(["sid.c0", "sid.c1", "sid.c2", "sid.new3", "sid.c4", "sid.c5"]);
  });
  it("forgets windows that ended long ago", () => {
    const merged = mergeWindows(windows(6), [], T0 + 5 * 30_000);
    expect(merged.map((w) => w.payload)).toEqual(["sid.c3", "sid.c4", "sid.c5"]);
  });
});

describe("countdown", () => {
  const w = { startMs: T0, endMs: T0 + 30_000 };
  it("runs from the whole window to nothing", () => {
    expect(countdown(w, T0)).toEqual({ remainingMs: 30_000, secondsLeft: 30, fraction: 1 });
    expect(countdown(w, T0 + 15_000)).toEqual({ remainingMs: 15_000, secondsLeft: 15, fraction: 0.5 });
  });
  it("rounds seconds up and never shows 0 while the window lasts", () => {
    expect(countdown(w, T0 + 29_100).secondsLeft).toBe(1);
    expect(countdown(w, T0 + 30_000)).toEqual({ remainingMs: 0, secondsLeft: 0, fraction: 0 });
  });
  it("clamps before the start and after the end", () => {
    expect(countdown(w, T0 - 5000).fraction).toBe(1);
    expect(countdown(w, T0 + 99_000).remainingMs).toBe(0);
  });
});

describe("displayState", () => {
  const ws = windows(20);
  it("shows the window of now with its countdown and horizon", () => {
    const s = displayState(ws, T0 + 31_000);
    expect(s.kind).toBe("showing");
    if (s.kind === "showing") {
      expect(s.window.payload).toBe("sid.c1");
      expect(s.countdown.secondsLeft).toBe(29);
      expect(s.horizonMs).toBe(20 * 30_000 - 31_000);
    }
  });
  it("waits when the next code starts later and is empty when the codes ran out", () => {
    expect(displayState(ws, T0 - 4000)).toEqual({ kind: "waiting", startsInMs: 4000 });
    expect(displayState(ws, T0 + 20 * 30_000 + 1)).toEqual({ kind: "empty" });
    expect(displayState([], T0)).toEqual({ kind: "empty" });
  });
  it("keeps showing the held codes with the connection gone (the offline horizon)", () => {
    // fetched 8 minutes ago: the codes still cover the next two minutes
    const s = displayState(ws, T0 + 8 * 60_000);
    expect(s.kind).toBe("showing");
    expect(connectivity(true, s.kind === "showing" ? s.horizonMs : 0)).toBe("offline");
  });
});

describe("when to fetch again", () => {
  const ws = windows(20);
  it("fetches when the codes in hand are running low", () => {
    expect(shouldRefresh({ windows: ws, nowMs: T0 + 7 * 60_000 + 1000, lastFetchDeviceMs: 1000, deviceMs: 2000 })).toBe(true);
  });
  it("fetches on a schedule while connected", () => {
    expect(shouldRefresh({ windows: ws, nowMs: T0, lastFetchDeviceMs: 0, deviceMs: REFRESH_EVERY_MS })).toBe(true);
    expect(shouldRefresh({ windows: ws, nowMs: T0, lastFetchDeviceMs: 0, deviceMs: REFRESH_EVERY_MS - 1 })).toBe(false);
  });
  it("uses a low-horizon threshold shorter than the ten minutes the API hands out", () => {
    expect(LOW_HORIZON_MS).toBeLessThan(10 * 60_000);
  });
});

describe("connectivity and clocks", () => {
  it("warns only after a failed fetch, and urgently under a minute", () => {
    expect(connectivity(false, 0)).toBe("ok");
    expect(connectivity(true, 5 * 60_000)).toBe("offline");
    expect(connectivity(true, URGENT_HORIZON_MS - 1)).toBe("ending");
  });
  it("counts whole minutes up and formats mm:ss", () => {
    expect(minutesLeft(61_000)).toBe(2);
    expect(minutesLeft(0)).toBe(0);
    expect(clock(0)).toBe("0:00");
    expect(clock(605)).toBe("10:05");
    expect(clock(-3)).toBe("0:00");
  });
});
