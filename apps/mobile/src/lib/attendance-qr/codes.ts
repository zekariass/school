import type { components } from '@school/api-client';

/**
 * The rotating code of a QR session on the teacher's display. `GET .../codes` hands out the code of the current window and the
 * windows of about the next ten minutes, so the display keeps rotating with no connection. This module is the pure part: it
 * turns that answer into a bank, picks the window to show for "now" (corrected by the server's clock), counts down, and says
 * when to ask again. The codes are secrets (anyone holding a window's code can check in during it): the bank lives in the
 * display screen's memory only, is never given to a query, a key, storage or a log, and is wiped when the screen goes.
 */

type QrCodes = components['schemas']['QrCodes'];

export interface CodeWindow {
  /** The code of the window (what a student's check-in sends). */
  readonly code: string;
  /** What the QR shows: the session id, a dot and the code. */
  readonly payload: string;
  readonly startsMs: number;
  readonly endsMs: number;
}

export interface CodeBank {
  readonly sessionId: string;
  /** Sorted by start. */
  readonly windows: readonly CodeWindow[];
  /** Server time minus device time when the answer arrived: the device's clock may be minutes off. */
  readonly offsetMs: number;
  readonly rotationSeconds: number | null;
}

/** Ask for new windows when less than this much is left of what the bank covers (online only). */
export const REFRESH_WHEN_LEFT_MS = 5 * 60_000;
/** Offline, warn when the codes run out in less than this. */
export const WARN_WHEN_LEFT_MS = 2 * 60_000;
/** How often an open display asks again while the bank has enough left (a failed ask is tried again after the same time). */
export const REFRESH_RETRY_MS = 20_000;

function timeOf(value: unknown): number | null {
  if (typeof value !== 'string') return null;
  const ms = Date.parse(value);
  return Number.isFinite(ms) ? ms : null;
}

/** The bank of an answer received at `receivedMs` (device clock); null when it holds no usable window. */
export function toBank(answer: QrCodes, receivedMs: number): CodeBank | null {
  const serverMs = timeOf(answer.serverTime);
  if (serverMs === null || typeof answer.sessionId !== 'string' || !Array.isArray(answer.codes)) return null;
  const windows: CodeWindow[] = [];
  for (const entry of answer.codes) {
    const startsMs = timeOf(entry.startsAt);
    const endsMs = timeOf(entry.endsAt);
    if (startsMs === null || endsMs === null || endsMs <= startsMs || !entry.payload || !entry.code) continue;
    windows.push({ code: entry.code, payload: entry.payload, startsMs, endsMs });
  }
  if (windows.length === 0) return null;
  windows.sort((a, b) => a.startsMs - b.startsMs);
  return {
    sessionId: answer.sessionId,
    windows,
    offsetMs: serverMs - receivedMs,
    rotationSeconds: typeof answer.rotationSeconds === 'number' ? answer.rotationSeconds : null,
  };
}

/** Adds the windows of a newer answer: later windows win, windows that are over are dropped, the newer clock offset is used. */
export function mergeBank(old: CodeBank | null, fresh: CodeBank, deviceNowMs: number): CodeBank {
  if (!old || old.sessionId !== fresh.sessionId) return fresh;
  const byStart = new Map<number, CodeWindow>();
  const cutoff = deviceNowMs + fresh.offsetMs;
  for (const window of [...old.windows, ...fresh.windows]) {
    if (window.endsMs <= cutoff) continue;
    byStart.set(window.startsMs, window);
  }
  const windows = [...byStart.values()].sort((a, b) => a.startsMs - b.startsMs);
  return { ...fresh, windows: windows.length > 0 ? windows : fresh.windows };
}

/** The server's time for a device time. */
export const serverNow = (bank: CodeBank, deviceNowMs: number): number => deviceNowMs + bank.offsetMs;

/** The window that covers "now" (server time), or null when the bank has none for this instant (run out, or not yet). */
export function currentWindow(bank: CodeBank, deviceNowMs: number): CodeWindow | null {
  const now = serverNow(bank, deviceNowMs);
  return bank.windows.find((window) => window.startsMs <= now && now < window.endsMs) ?? null;
}

/** Milliseconds from now until the last window ends (0 when there is none left). */
export function coverageLeftMs(bank: CodeBank, deviceNowMs: number): number {
  const last = bank.windows[bank.windows.length - 1];
  return last ? Math.max(0, last.endsMs - serverNow(bank, deviceNowMs)) : 0;
}

/** True when a fresh answer should be asked for: nothing shows now, or the bank is running low. */
export function needsRefresh(bank: CodeBank | null, deviceNowMs: number): boolean {
  if (!bank) return true;
  return currentWindow(bank, deviceNowMs) === null || coverageLeftMs(bank, deviceNowMs) < REFRESH_WHEN_LEFT_MS;
}

export interface Countdown {
  /** Whole seconds until the code changes (at least 1 while it shows). */
  readonly seconds: number;
  /** 0..1 of the window that is left, for the ring. */
  readonly fraction: number;
}

export function countdownOf(window: CodeWindow, bank: CodeBank, deviceNowMs: number): Countdown {
  const left = Math.max(0, window.endsMs - serverNow(bank, deviceNowMs));
  const span = window.endsMs - window.startsMs;
  return { seconds: Math.max(1, Math.ceil(left / 1000)), fraction: span > 0 ? Math.min(1, left / span) : 0 };
}

/**
 * What the display should say about its codes: all fine; the codes will run out soon and nothing could be fetched (offline);
 * or nothing shows any more.
 */
export type CodeHealth = 'ok' | 'running-low' | 'ended';

export function codeHealth(bank: CodeBank | null, deviceNowMs: number): CodeHealth {
  if (!bank || currentWindow(bank, deviceNowMs) === null) return 'ended';
  return coverageLeftMs(bank, deviceNowMs) < WARN_WHEN_LEFT_MS ? 'running-low' : 'ok';
}

/** Whether the phone's clock and the server's differ enough to be worth telling the teacher (the code still follows the server). */
export const CLOCK_SKEW_WARN_MS = 60_000;
export const clockIsOff = (bank: CodeBank): boolean => Math.abs(bank.offsetMs) >= CLOCK_SKEW_WARN_MS;
