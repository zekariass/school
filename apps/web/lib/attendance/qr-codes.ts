/**
 * The rotating attendance code on the teacher's (or manager's) display, pure parts (M7e-b).
 *
 * The API hands out the code of the current window and of the windows ahead (about ten minutes), each with the
 * instants it covers. The display keeps them in React state only (never storage, never the query cache, never a URL)
 * and picks the one for "now" itself, so it keeps rotating when the connection drops. "Now" is the device's clock moved
 * by the offset the API's `serverTime` revealed, so a projector with a wrong clock still shows the right code. The
 * server accepts the code of its own window and of the window after it, so a small error is harmless, but the display
 * never relies on that.
 */

/** What the display needs of one code window (the API's `QrCode`, with the instants parsed). */
export interface CodeWindow {
  startMs: number;
  endMs: number;
  /** The text of the QR: the session id, a dot and the code. A secret: memory only. */
  payload: string;
}

export interface WireCode {
  startsAt: string;
  endsAt: string;
  payload: string;
}

/** Windows that follow each other with a gap of at most this many ms count as continuous. */
const CONTIGUOUS_TOLERANCE_MS = 1_000;
/** Windows that ended longer ago than this are dropped when merging (nothing needs them). */
const KEEP_PAST_MS = 60_000;

/** Fetch again when the codes in hand last less than this many ms (the API hands out about ten minutes). */
export const LOW_HORIZON_MS = 3 * 60_000;
/** Fetch again at least this often while connected, so the horizon stays long. */
export const REFRESH_EVERY_MS = 2 * 60_000;
/** Below this many ms of codes left while a fetch is failing, the display warns that it is about to stop. */
export const URGENT_HORIZON_MS = 60_000;

/** Parses the API's codes: drops any with unusable instants or an empty payload, sorts by start, one per start. */
export function toWindows(codes: readonly WireCode[]): CodeWindow[] {
  const byStart = new Map<number, CodeWindow>();
  for (const code of codes) {
    const startMs = Date.parse(code.startsAt);
    const endMs = Date.parse(code.endsAt);
    if (!Number.isFinite(startMs) || !Number.isFinite(endMs) || endMs <= startMs || !code.payload) continue;
    byStart.set(startMs, { startMs, endMs, payload: code.payload });
  }
  return [...byStart.values()].sort((a, b) => a.startMs - b.startMs);
}

/** Keeps what is held and adds what was fetched (the fetched one wins for the same start); forgets old windows. */
export function mergeWindows(held: readonly CodeWindow[], fetched: readonly CodeWindow[], nowMs: number): CodeWindow[] {
  const byStart = new Map<number, CodeWindow>();
  for (const w of held) byStart.set(w.startMs, w);
  for (const w of fetched) byStart.set(w.startMs, w);
  return [...byStart.values()].filter((w) => w.endMs > nowMs - KEEP_PAST_MS).sort((a, b) => a.startMs - b.startMs);
}

/** How far the server's clock is ahead of this device's (server minus device, ms); 0 when the answer is unusable. */
export function clockOffsetMs(serverTimeIso: string | undefined, receivedAtMs: number): number {
  const server = serverTimeIso ? Date.parse(serverTimeIso) : Number.NaN;
  return Number.isFinite(server) ? server - receivedAtMs : 0;
}

/** The server's idea of "now" for a device reading. */
export const serverNow = (deviceMs: number, offsetMs: number): number => deviceMs + offsetMs;

/** The window that covers `nowMs` (start inclusive, end exclusive), or null. */
export function windowAt(windows: readonly CodeWindow[], nowMs: number): CodeWindow | null {
  return windows.find((w) => w.startMs <= nowMs && nowMs < w.endMs) ?? null;
}

/** The first window that starts after `nowMs`, or null. */
export function windowAfter(windows: readonly CodeWindow[], nowMs: number): CodeWindow | null {
  return windows.find((w) => w.startMs > nowMs) ?? null;
}

/**
 * How many ms of unbroken codes the device holds from `nowMs` on (0 when none covers now): the time the display can run
 * with no connection at all.
 */
export function horizonMs(windows: readonly CodeWindow[], nowMs: number): number {
  let current = windowAt(windows, nowMs);
  if (!current) return 0;
  let end = current.endMs;
  for (;;) {
    const following: CodeWindow | undefined = windows.find((w) => w.startMs > current!.startMs && w.startMs <= end + CONTIGUOUS_TOLERANCE_MS && w.endMs > end);
    if (!following) break;
    end = following.endMs;
    current = following;
  }
  return end - nowMs;
}

export interface Countdown {
  remainingMs: number;
  /** Whole seconds left, never below 1 while the window lasts (a display must not show 0 and a code at once). */
  secondsLeft: number;
  /** 1 at the start of the window, 0 at its end: the share of the ring still to run. */
  fraction: number;
}

/** The countdown of a window at `nowMs`. */
export function countdown(window: Pick<CodeWindow, "startMs" | "endMs">, nowMs: number): Countdown {
  const length = Math.max(1, window.endMs - window.startMs);
  const remainingMs = Math.min(length, Math.max(0, window.endMs - nowMs));
  return { remainingMs, secondsLeft: remainingMs <= 0 ? 0 : Math.max(1, Math.ceil(remainingMs / 1000)), fraction: remainingMs / length };
}

export type DisplayState =
  /** A code covers now. */
  | { kind: "showing"; window: CodeWindow; countdown: Countdown; horizonMs: number }
  /** No code covers now, but one starts later (the clock moved, or a gap): wait for it. */
  | { kind: "waiting"; startsInMs: number }
  /** Nothing is held that covers now or later: the display has run out. */
  | { kind: "empty" };

/** What the display shows at `nowMs` (server time). */
export function displayState(windows: readonly CodeWindow[], nowMs: number): DisplayState {
  const current = windowAt(windows, nowMs);
  if (current) return { kind: "showing", window: current, countdown: countdown(current, nowMs), horizonMs: horizonMs(windows, nowMs) };
  const next = windowAfter(windows, nowMs);
  return next ? { kind: "waiting", startsInMs: next.startMs - nowMs } : { kind: "empty" };
}

/** True when the display should ask the API for more codes now. */
export function shouldRefresh(input: { windows: readonly CodeWindow[]; nowMs: number; lastFetchDeviceMs: number; deviceMs: number }): boolean {
  if (input.deviceMs - input.lastFetchDeviceMs >= REFRESH_EVERY_MS) return true;
  return horizonMs(input.windows, input.nowMs) < LOW_HORIZON_MS;
}

export type Connectivity = "ok" | "offline" | "ending";

/**
 * "ok": the last fetch worked. "offline": it failed but the held codes still run. "ending": it failed and less than a
 * minute of codes is left, so the teacher must reconnect.
 */
export function connectivity(failing: boolean, horizon: number): Connectivity {
  if (!failing) return "ok";
  return horizon < URGENT_HORIZON_MS ? "ending" : "offline";
}

/** Whole minutes (rounded up) of codes left, for the "works offline for about n minutes" notice. */
export const minutesLeft = (ms: number): number => Math.max(0, Math.ceil(ms / 60_000));

/** mm:ss of a number of seconds (for a long countdown such as the time the session has left). */
export function clock(totalSeconds: number): string {
  const s = Math.max(0, Math.floor(totalSeconds));
  const minutes = Math.floor(s / 60);
  return `${minutes}:${String(s % 60).padStart(2, "0")}`;
}
