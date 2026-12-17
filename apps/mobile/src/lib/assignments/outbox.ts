/**
 * The memory-only outbox of hand-ins that did not reach the server yet (M17, step 5: offline drafts on the phone).
 *
 * What a child hands in (words, photos) is children's own work, so, unlike attendance marks (`lib/sync`), nothing here is ever
 * written to SQLite, AsyncStorage or the query cache; the only thing on the device's disk is the converted picture in the app's
 * cache folder, deleted as soon as the hand-in is sent, given up, or the session ends. A hand-in that cannot be sent (no network,
 * a 5xx, a 429) stays as "Waiting to send" and is tried again with backoff, when the phone is online again and when the app
 * returns to the foreground, always with the SAME `clientOpId` (the API answers a replay of an attempt before any other rule, so a
 * hand-in that did arrive is never made twice). Pictures already uploaded are remembered (`uploaded`), so a retry does not upload
 * them again. When the app is closed or the session ends the unsent work is gone: the screen says so before it is left.
 *
 * Lateness is the server's clock, never the phone's: a hand-in that reaches the API after the deadline is judged there (late, or
 * refused when late work is off: a final answer the child reads in the API's own words).
 *
 * Pure: the transport, the clock, the timers and the random source are injected, so vitest drives it without a device.
 *
 * Rules (the same as the messaging outbox, `lib/messaging/outbox.ts`, whose classification and backoff this reuses):
 * - Retryable: no answer, 408, 425, 429 (`Retry-After` honoured), 5xx and 401 (the session layer renews or ends the session).
 *   Final: any other 4xx (the API's localized `problem.detail` is kept and shown; nothing is resent until the person acts).
 * - After `maxAutoRetryMs` without success the automatic retries stop (the person taps to try again).
 * - One live hand-in per line (assignment and student): a second one is not queued behind it.
 */

import { DEFAULT_MAX_AUTO_RETRY_MS, classifyFailure as classifyHttpFailure, retryDelayMs, type SendProblem } from '@/lib/messaging/outbox';

import type { Submission } from './types';

export type { SendProblem } from '@/lib/messaging/outbox';

/** A picture on the device, already converted to JPEG, waiting for a connection to be uploaded. */
export interface PhotoDraft {
  /** Local key (the list key and the handle of its upload). */
  key: string;
  uri: string;
  fileName: string;
  sizeBytes: number;
}

/** `sent`: the API accepted it; the entry stays for one tick so the stored attempt appears before the card goes (no flicker). */
export type HandInStatus = 'queued' | 'sending' | 'waiting' | 'failed' | 'sent';

/** Where a `sending` hand-in is: putting its pictures on the server (and, for a document, "Checking the file…"), or handing in. */
export type HandInStage = 'uploading' | 'scanning' | 'sending';

export interface HandInEntry {
  readonly clientOpId: string;
  readonly schoolId: string;
  readonly assignmentId: string;
  /** Set when a guardian hands in for a child; empty for a student. */
  readonly studentId: string | undefined;
  /** The words. Memory only. */
  readonly text: string;
  /** New pictures on the device, in order. */
  readonly photos: readonly PhotoDraft[];
  /** Pictures that were already uploaded for earlier tries: photo key to media id. */
  readonly uploaded: Readonly<Record<string, string>>;
  /** Files that were already on the draft being finished (kept). */
  readonly keptMediaIds: readonly string[];
  /** Set when a draft started elsewhere is finished: its words and files are replaced, then it is handed in. */
  readonly draftSubmissionId: string | undefined;
  /** Group work: the group's id (never its name). */
  readonly groupId: string | undefined;
  /** Group work: the version of the shared draft the words were written against; the API refuses a newer one. */
  readonly draftVersion: number | undefined;
  /** The draft was edited on the server already (a retry goes straight to handing in). */
  readonly patched: boolean;
  /** When the person pressed "Hand in" (ms). */
  readonly createdAt: number;
  readonly status: HandInStatus;
  readonly stage: HandInStage | undefined;
  readonly attempts: number;
  readonly nextAttemptAt: number | undefined;
  /** Why it failed or is waiting. */
  readonly problem: SendProblem | undefined;
  /** `failed` because the automatic retries ran out, not because the API refused. */
  readonly gaveUp: boolean;
}

export interface HandInInput {
  clientOpId: string;
  schoolId: string;
  assignmentId: string;
  studentId?: string | undefined;
  text: string;
  photos?: readonly PhotoDraft[];
  keptMediaIds?: readonly string[];
  draftSubmissionId?: string | undefined;
  groupId?: string | undefined;
  draftVersion?: number | undefined;
}

/** The line a hand-in belongs to: one assignment, one student (a student's own line has no student id). */
export const lineOf = (assignmentId: string, studentId?: string): string => `${assignmentId}:${studentId ?? 'self'}`;

export const lineOfEntry = (entry: Pick<HandInEntry, 'assignmentId' | 'studentId'>): string => lineOf(entry.assignmentId, entry.studentId);

/** The files of a hand-in in order: the kept ones, then the new pictures that are uploaded. */
export function mediaIdsOf(entry: Pick<HandInEntry, 'keptMediaIds' | 'photos' | 'uploaded'>): string[] {
  return [...entry.keptMediaIds, ...entry.photos.map((photo) => entry.uploaded[photo.key]).filter((id): id is string => !!id)];
}

/** The new pictures that still have to be uploaded. */
export const pendingPhotos = (entry: Pick<HandInEntry, 'photos' | 'uploaded'>): PhotoDraft[] => entry.photos.filter((photo) => !entry.uploaded[photo.key]);

export type SendOutcome =
  | { kind: 'sent'; result: Submission }
  | { kind: 'retry'; retryAfterMs?: number | undefined; problem?: SendProblem | undefined }
  | { kind: 'final'; problem: SendProblem };

/**
 * Sorts a failed HTTP call into retry or final (the messaging outbox's rule, shared): `status` is undefined when there was no
 * answer at all (offline, timeout).
 */
export function classifyFailure(failure: Parameters<typeof classifyHttpFailure>[0]): Exclude<SendOutcome, { kind: 'sent' }> {
  return classifyHttpFailure(failure) as Exclude<SendOutcome, { kind: 'sent' }>;
}

/** What the transport tells the outbox while it works, so a retry skips what was already done. */
export interface SendHooks {
  uploaded(photoKey: string, mediaId: string): void;
  patched(): void;
  stage(stage: HandInStage): void;
}

export interface OutboxTransport {
  send(entry: HandInEntry, hooks: SendHooks): Promise<SendOutcome>;
}

export interface OutboxScheduler {
  set(fn: () => void, ms: number): unknown;
  clear(handle: unknown): void;
}

/** Why an entry left the outbox: `sent` (nothing left to clean but the pictures), `discarded` or `edited` (uploads nobody attached), `cleared` (sign-out). */
export type ReleaseReason = 'sent' | 'discarded' | 'edited' | 'cleared';

export interface OutboxOptions {
  transport: OutboxTransport;
  now: () => number;
  scheduler: OutboxScheduler;
  random?: () => number;
  /** Called once per accepted hand-in with the stored attempt; the entry is still in the list for one tick. */
  onSent?: (entry: HandInEntry, result: Submission) => void;
  /** Called once when an entry leaves for good: delete its pictures from the device (and, unless `sent` or `cleared`, its unused uploads). */
  onRelease?: (entry: HandInEntry, reason: ReleaseReason) => void;
  maxAutoRetryMs?: number;
}

type Listener = () => void;

export class HandInOutbox {
  private readonly transport: OutboxTransport;
  private readonly now: () => number;
  private readonly scheduler: OutboxScheduler;
  private readonly random: () => number;
  private readonly onSent: ((entry: HandInEntry, result: Submission) => void) | undefined;
  private readonly onRelease: ((entry: HandInEntry, reason: ReleaseReason) => void) | undefined;
  private readonly maxAutoRetryMs: number;

  private items: HandInEntry[] = [];
  private timers = new Map<string, unknown>();
  private listeners = new Set<Listener>();
  /** Bumped by `clear()`: answers of requests started before it are ignored. */
  private generation = 0;
  private snapshotCache: readonly HandInEntry[] = [];

  constructor(options: OutboxOptions) {
    this.transport = options.transport;
    this.now = options.now;
    this.scheduler = options.scheduler;
    this.random = options.random ?? Math.random;
    this.onSent = options.onSent;
    this.onRelease = options.onRelease;
    this.maxAutoRetryMs = options.maxAutoRetryMs ?? DEFAULT_MAX_AUTO_RETRY_MS;
  }

  // --- reading (useSyncExternalStore) ---------------------------------------------------------------------------------------

  subscribe = (listener: Listener): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  /** All entries, oldest first. The same array until something changes. */
  getSnapshot = (): readonly HandInEntry[] => this.snapshotCache;

  /** The live hand-in of a line (an assignment and a student), if any. */
  entryFor(assignmentId: string, studentId?: string): HandInEntry | undefined {
    const line = lineOf(assignmentId, studentId);
    return this.items.find((entry) => lineOfEntry(entry) === line);
  }

  /** Whether anything still has to be sent or was not sent (the screens warn before the app is left). */
  hasUnsent(): boolean {
    return this.items.some((entry) => entry.status !== 'sent');
  }

  // --- acting ----------------------------------------------------------------------------------------------------------------

  /** Adds a hand-in and tries to send it at once. A line with a live hand-in keeps that one (the screen shows it instead of the form). */
  enqueue(input: HandInInput): HandInEntry {
    const existing = this.entryFor(input.assignmentId, input.studentId);
    if (existing) return existing;
    const entry: HandInEntry = {
      clientOpId: input.clientOpId,
      schoolId: input.schoolId,
      assignmentId: input.assignmentId,
      studentId: input.studentId,
      text: input.text,
      photos: [...(input.photos ?? [])],
      uploaded: {},
      keptMediaIds: [...(input.keptMediaIds ?? [])],
      draftSubmissionId: input.draftSubmissionId,
      groupId: input.groupId,
      draftVersion: input.draftVersion,
      patched: false,
      createdAt: this.now(),
      status: 'queued',
      stage: undefined,
      attempts: 0,
      nextAttemptAt: undefined,
      problem: undefined,
      gaveUp: false,
    };
    this.items = [...this.items, entry];
    this.changed();
    this.pump(entry);
    return entry;
  }

  /** "Try again" on a waiting or failed hand-in: now, with the same `clientOpId`. */
  retryNow(clientOpId: string): void {
    const entry = this.find(clientOpId);
    if (!entry || entry.status === 'sending' || entry.status === 'queued' || entry.status === 'sent') return;
    this.cancelTimer(clientOpId);
    this.replace(clientOpId, { status: 'queued', nextAttemptAt: undefined, problem: undefined, gaveUp: false });
    this.pump(this.find(clientOpId)!);
  }

  /** The person gave the hand-in up: its pictures leave the device. A request already on its way may still arrive. */
  discard(clientOpId: string): void {
    this.remove(clientOpId, 'discarded');
  }

  /** The person wants to change a failed hand-in: it leaves the outbox, its pictures stay on the device for the form. */
  takeForEditing(clientOpId: string): HandInEntry | undefined {
    const entry = this.find(clientOpId);
    if (!entry || entry.status === 'sending') return undefined;
    this.remove(clientOpId, 'edited');
    return entry;
  }

  /** The network is back or the app returned to the foreground: attempts that were waiting for their timer go now. */
  kick(): void {
    for (const entry of this.items.filter((candidate) => candidate.status === 'waiting')) {
      this.cancelTimer(entry.clientOpId);
      this.replace(entry.clientOpId, { status: 'queued', nextAttemptAt: undefined });
      this.pump(this.find(entry.clientOpId)!);
    }
  }

  /** Sign-out or end of the session: nothing survives, nothing is sent any more, answers still on their way are ignored. */
  clear(): void {
    this.generation += 1;
    for (const handle of this.timers.values()) this.scheduler.clear(handle);
    this.timers.clear();
    const gone = this.items;
    this.items = [];
    this.changed();
    for (const entry of gone) this.onRelease?.(entry, 'cleared');
  }

  // --- internals -------------------------------------------------------------------------------------------------------------

  private find(clientOpId: string): HandInEntry | undefined {
    return this.items.find((entry) => entry.clientOpId === clientOpId);
  }

  private replace(clientOpId: string, patch: Partial<Omit<HandInEntry, 'clientOpId' | 'schoolId' | 'assignmentId' | 'studentId'>>): void {
    this.items = this.items.map((entry) => (entry.clientOpId === clientOpId ? { ...entry, ...patch } : entry));
    this.changed();
  }

  private remove(clientOpId: string, reason: ReleaseReason): void {
    const entry = this.find(clientOpId);
    if (!entry) return;
    this.cancelTimer(clientOpId);
    this.items = this.items.filter((item) => item.clientOpId !== clientOpId);
    this.changed();
    this.onRelease?.(entry, reason);
  }

  private changed(): void {
    this.snapshotCache = this.items;
    for (const listener of [...this.listeners]) listener();
  }

  private cancelTimer(clientOpId: string): void {
    const handle = this.timers.get(clientOpId);
    if (handle !== undefined) {
      this.scheduler.clear(handle);
      this.timers.delete(clientOpId);
    }
  }

  /** Starts, or schedules, the next attempt of an entry. */
  private pump(entry: HandInEntry): void {
    const current = this.find(entry.clientOpId);
    if (!current || current.status === 'sending' || current.status === 'failed' || current.status === 'sent') return;
    if (current.status === 'waiting') {
      if (this.timers.has(current.clientOpId)) return;
      const due = current.nextAttemptAt ?? this.now();
      this.timers.set(
        current.clientOpId,
        this.scheduler.set(() => {
          this.timers.delete(current.clientOpId);
          this.replace(current.clientOpId, { status: 'queued', nextAttemptAt: undefined });
          const next = this.find(current.clientOpId);
          if (next) this.pump(next);
        }, Math.max(0, due - this.now())),
      );
      return;
    }
    void this.attempt(current);
  }

  private async attempt(entry: HandInEntry): Promise<void> {
    const generation = this.generation;
    this.replace(entry.clientOpId, { status: 'sending', stage: pendingPhotos(entry).length > 0 ? 'uploading' : 'sending', attempts: entry.attempts + 1 });
    const hooks: SendHooks = {
      uploaded: (photoKey, mediaId) => {
        if (generation !== this.generation) return;
        const live = this.find(entry.clientOpId);
        if (live) this.replace(entry.clientOpId, { uploaded: { ...live.uploaded, [photoKey]: mediaId } });
      },
      patched: () => {
        if (generation === this.generation && this.find(entry.clientOpId)) this.replace(entry.clientOpId, { patched: true });
      },
      stage: (stage) => {
        if (generation === this.generation && this.find(entry.clientOpId)) this.replace(entry.clientOpId, { stage });
      },
    };
    let outcome: SendOutcome;
    try {
      outcome = await this.transport.send(this.find(entry.clientOpId)!, hooks);
    } catch {
      outcome = { kind: 'retry' };
    }
    if (generation !== this.generation) return; // signed out meanwhile
    const current = this.find(entry.clientOpId);
    if (!current) return; // discarded while on its way

    if (outcome.kind === 'sent') {
      this.replace(entry.clientOpId, { status: 'sent', stage: undefined, nextAttemptAt: undefined, problem: undefined });
      this.onSent?.(current, outcome.result);
      // One tick later the card goes (the cache has the stored attempt by then), and the pictures leave the device.
      this.timers.set(
        entry.clientOpId,
        this.scheduler.set(() => {
          this.timers.delete(entry.clientOpId);
          this.remove(entry.clientOpId, 'sent');
        }, 0),
      );
    } else if (outcome.kind === 'final') {
      this.replace(entry.clientOpId, { status: 'failed', stage: undefined, problem: outcome.problem, nextAttemptAt: undefined, gaveUp: false });
    } else if (this.now() - current.createdAt >= this.maxAutoRetryMs) {
      this.replace(entry.clientOpId, { status: 'failed', stage: undefined, problem: outcome.problem, nextAttemptAt: undefined, gaveUp: true });
    } else {
      const delay = retryDelayMs(current.attempts, outcome.retryAfterMs, this.random);
      this.replace(entry.clientOpId, { status: 'waiting', stage: undefined, nextAttemptAt: this.now() + delay, problem: outcome.problem });
      this.pump(this.find(entry.clientOpId)!);
    }
  }
}
