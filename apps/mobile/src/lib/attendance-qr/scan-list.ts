import type { SyncEvent } from '@/lib/sync/types';

import type { ScanKey } from './labels';

import { describeCardScan, readCheckinBody, resultOfProblem, type CheckinOutcome, type ResultCode, type ScannedPerson, type Tone } from './results';

/**
 * The result list of the teacher's card scanner: one entry per scan, first "saved" (queued in the outbox with a
 * `clientOpId`), then settled by what the server answered. Memory only (a scan names a child): it lives in the scanner
 * screen's state and goes with the screen. Pure.
 */

export type EntryKind =
  /** In the outbox, not answered yet (offline, or just sent). */
  | 'queued'
  /** The server answered about a person (accepted, already marked, clash...). */
  | 'answered'
  /** The server refused for good; the code says what the app may say. */
  | 'refused'
  /** The scan waited too long (a day) and was given up. */
  | 'expired'
  /** The token did not survive a restart: nothing to send. */
  | 'lost';

export interface ScanEntry {
  /** The `clientOperationId` of the scan. */
  readonly opId: string;
  readonly scannedAt: number;
  /** What the teacher chose for the scan. */
  readonly status: 'PRESENT' | 'LATE';
  readonly minutesLate: number | null;
  readonly kind: EntryKind;
  /** `answered`: what the API said (with the person, when it named one). */
  readonly outcome?: CheckinOutcome;
  /** `refused`: the result the problem code stands for (null: a code the app has no words for) and the API's own sentence. */
  readonly refusedAs?: ResultCode | null;
  readonly detail?: string | null;
}

export const MAX_ENTRIES = 60;

export function addQueued(entries: readonly ScanEntry[], entry: Pick<ScanEntry, 'opId' | 'scannedAt' | 'status' | 'minutesLate'>): ScanEntry[] {
  if (entries.some((candidate) => candidate.opId === entry.opId)) return [...entries];
  const queued: ScanEntry = { ...entry, kind: 'queued' };
  return [queued, ...entries].slice(0, MAX_ENTRIES);
}

function update(entries: readonly ScanEntry[], opId: string, patch: Partial<ScanEntry>): ScanEntry[] {
  return entries.map((entry) => (entry.opId === opId ? { ...entry, ...patch } : entry));
}

const has = (entries: readonly ScanEntry[], opId: string): boolean => entries.some((entry) => entry.opId === opId);

/** Applies one outbox event to the list. Events of scans that are not on this screen are ignored. */
export function applyEvent(entries: readonly ScanEntry[], event: SyncEvent): ScanEntry[] {
  if (event.item.type !== 'ATTENDANCE_CHECKIN' || !has(entries, event.item.opId)) return [...entries];
  const opId = event.item.opId;
  switch (event.type) {
    case 'applied':
    case 'conflict': {
      const outcome = readCheckinBody(event.state);
      if (!outcome) return update(entries, opId, { kind: 'refused', refusedAs: null, detail: null });
      return update(entries, opId, { kind: 'answered', outcome });
    }
    case 'rejected':
      return update(entries, opId, {
        kind: event.problem.code === 'sync.scan_lost' ? 'lost' : 'refused',
        refusedAs: resultOfProblem(event.problem.code),
        detail: event.problem.detail || null,
      });
    case 'expired':
      return update(entries, opId, { kind: 'expired' });
    case 'discarded':
      return entries.filter((entry) => entry.opId !== opId);
    default:
      return [...entries];
  }
}

export interface EntryView {
  readonly tone: Tone;
  /** Catalog key after `mobile.attendanceQr.`. */
  readonly key: ScanKey;
  /** The first name, only when the API returned one. */
  readonly name: string | null;
  readonly person: ScannedPerson | null;
  /** Show the API's own sentence beneath (a refusal the app has no words for). */
  readonly detail: string | null;
}

/** How an entry reads. `offline`: the phone has no connection (a queued scan then waits, else it is being sent). */
export function viewOf(entry: ScanEntry, offline: boolean): EntryView {
  switch (entry.kind) {
    case 'queued':
      return { tone: 'info', key: offline ? 'scan.queuedOffline' : 'scan.sending', name: null, person: null, detail: null };
    case 'answered': {
      const outcome = entry.outcome!;
      const { tone, key } = describeCardScan(outcome);
      return { tone, key, name: outcome.person?.firstName ?? null, person: outcome.person, detail: null };
    }
    case 'refused': {
      if (entry.refusedAs) {
        const { tone, key } = describeCardScan({ result: entry.refusedAs, status: null, minutesLate: null, person: null, code: null, detail: null });
        return { tone, key, name: null, person: null, detail: null };
      }
      return { tone: 'error', key: 'scan.refused', name: null, person: null, detail: entry.detail ?? null };
    }
    case 'expired':
      return { tone: 'warning', key: 'scan.expired', name: null, person: null, detail: null };
    case 'lost':
      return { tone: 'error', key: 'scan.lost', name: null, person: null, detail: null };
  }
}

/**
 * How the answer of the outbox to a scan reads (for the sound and haptic the moment it arrives), or null for an event that
 * is not about a card scan. Built by applying the event to a fresh entry of the same scan.
 */
export function viewOfEvent(event: SyncEvent, offline = false): EntryView | null {
  if (event.item.type !== 'ATTENDANCE_CHECKIN') return null;
  const base: ScanEntry = {
    opId: event.item.opId,
    scannedAt: event.item.createdAt,
    status: event.item.payload.status,
    minutesLate: event.item.payload.minutesLate ?? null,
    kind: 'queued',
  };
  const [entry] = applyEvent([base], event);
  return entry ? viewOf(entry, offline) : null;
}

/** How many scans still wait for an answer. */
export const waitingCount = (entries: readonly ScanEntry[]): number => entries.filter((entry) => entry.kind === 'queued').length;

/** A tally of what this session's scans came to (the header of the list). */
export function tally(entries: readonly ScanEntry[]): { here: number; late: number; problems: number; waiting: number } {
  let here = 0;
  let late = 0;
  let problems = 0;
  let waiting = 0;
  for (const entry of entries) {
    if (entry.kind === 'queued') waiting++;
    else if (entry.kind === 'answered' && entry.outcome?.result === 'ACCEPTED') {
      here++;
      if (entry.outcome.status === 'LATE') late++;
    } else if (entry.kind === 'answered' && entry.outcome?.result === 'REJECTED_DUPLICATE') {
      // Already marked the same: nothing wrong, nothing new.
    } else problems++;
  }
  return { here, late, problems, waiting };
}
