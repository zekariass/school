import { hashString } from '@/lib/people/avatar';
import { isCardToken } from '@/lib/sync/operations';
import { isUuid } from '@/lib/sync/types';

/**
 * What a camera read means. Pure: the screens call it for every frame that sees a code, so it must be cheap and must never
 * keep or echo what it read.
 *
 * - A rotating code (the teacher's screen) is `{sessionId}.{code}`: the session id, a dot and the code of the window (22
 *   URL-safe characters). A student or a staff member scans it; the part after the dot is what the check-in sends.
 * - A card (a student's or staff member's static credential) is the bare token. The teacher's scanner accepts a card only.
 * - Anything else is not ours and is never sent anywhere.
 */

export type ScanKind =
  | { readonly kind: 'rotating'; readonly sessionId: string; readonly code: string }
  | { readonly kind: 'card'; readonly token: string }
  | { readonly kind: 'unknown' };

const CODE_PATTERN = /^[A-Za-z0-9_-]{16,64}$/;

export function classifyScan(data: string): ScanKind {
  const text = data.trim();
  const dot = text.indexOf('.');
  if (dot > 0) {
    const sessionId = text.slice(0, dot);
    const code = text.slice(dot + 1);
    if (isUuid(sessionId) && CODE_PATTERN.test(code)) return { kind: 'rotating', sessionId: sessionId.toLowerCase(), code };
    return { kind: 'unknown' };
  }
  return isCardToken(text) ? { kind: 'card', token: text } : { kind: 'unknown' };
}

/** What the scanner of the card scanner (teacher, manager) takes from a read: a card, or nothing. */
export function cardTokenOf(data: string): string | null {
  const scan = classifyScan(data);
  return scan.kind === 'card' ? scan.token : null;
}

/** Cooldown after a result is shown before the camera reads again (the camera sees one code many times a second). */
export const SCAN_COOLDOWN_MS = 1_800;

/**
 * The same read within `windowMs` is one scan locally (the camera sees a held card many times a second; a card in view
 * should not become ten operations). The server still decides: this only saves requests, it is not a guard against replay.
 * A scanned value is a secret, so only a short fingerprint of it is kept (two 32-bit hashes and the length: not the value,
 * and not enough to rebuild it), in memory, for the window.
 */
export class ScanDeduper {
  private seen = new Map<string, number>();

  constructor(
    private readonly windowMs: number,
    private readonly now: () => number,
  ) {}

  private static fingerprint(value: string): string {
    return `${hashString(value)}.${hashString([...value].reverse().join(''))}.${value.length}`;
  }

  /** True the first time `value` is seen within the window (and records its fingerprint); false for a repeat. */
  accept(value: string): boolean {
    const at = this.now();
    this.forget(at);
    const key = ScanDeduper.fingerprint(value);
    if (this.seen.has(key)) return false;
    this.seen.set(key, at);
    return true;
  }

  /** Drops a value at once (a refused scan can be tried again straight away). */
  release(value: string): void {
    this.seen.delete(ScanDeduper.fingerprint(value));
  }

  clear(): void {
    this.seen.clear();
  }

  private forget(at: number): void {
    for (const [key, seenAt] of this.seen) {
      if (at - seenAt >= this.windowMs) this.seen.delete(key);
    }
  }
}

/** The device clock, for the de-duplication windows. */
export const systemNow = (): number => Date.now();

/** The window of a card scanned by a teacher: the same card is one scan for a few seconds. */
export const CARD_DEDUPE_MS = 4_000;
/** The window of a class code read by a student. */
export const CODE_DEDUPE_MS = 3_000;
