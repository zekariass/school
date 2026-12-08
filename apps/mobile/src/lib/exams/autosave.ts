import type { AnswerEntry, QuizAnswer } from '@/lib/quizzes/types';

import { fingerprint } from './fingerprint';
import type { ExamSaved } from './types';

/**
 * Saving a running exam to the API, and nowhere else. What is not saved yet lives in this object, in memory (never on disk: an
 * exam paper and a child's answers are not kept on the phone), is sent again when the connection is back, and is lost only if
 * the app is closed first.
 *
 * Every request carries a **sequence** that grows with each new request of the attempt. The rules, which the API relies on:
 * - one request at a time, in order;
 * - a request that did not get a definitive answer is sent again **unchanged, with the same sequence**: the API applies a
 *   sequence once, so the retry of a request that had arrived is harmless, and newer answers wait for the next sequence;
 * - an answer `replayed` says only that the number was already used, not by whom (our own sending that had arrived, or another
 *   device). It is never counted as saved: the same answers go again under the next number (a few times at most);
 * - a pending backoff or `Retry-After` is kept: coming back to the app or to the network does not send earlier; but it never
 *   runs past the end of the exam (the API takes answers only for a short grace after the deadline), so it is cut to the time
 *   left plus a small margin;
 * - the attempt being over ends the saving; another device holding the attempt stops it until this device takes it back, and
 *   then only answers the school's side has not changed meanwhile are sent.
 */
export type SaveStatus = 'idle' | 'pending' | 'saving' | 'saved' | 'retrying' | 'failed' | 'closed' | 'device';

export type SaveFailure =
  | { kind: 'retry'; afterMs?: number }
  /** `unavailable`: the exam is no longer there for this student (404), which is not the same as time being over. */
  | { kind: 'closed'; unavailable?: boolean }
  | { kind: 'device' }
  | { kind: 'rejected'; message: string };

export interface SequencedRequest {
  sequence: number;
  answers: AnswerEntry[];
}

export interface AutosaveDeps {
  send: (request: SequencedRequest) => Promise<ExamSaved>;
  classify: (error: unknown) => SaveFailure;
  onStatus: (status: SaveStatus, message?: string) => void;
  onSaved: (saved: ExamSaved) => void;
  onClosed: (unavailable: boolean) => void;
  onDeviceChanged: () => void;
  /** The time left before the deadline, in milliseconds (the server's clock); `null` without a deadline. */
  timeLeftMs?: () => number | null;
  /** The last sequence the API applied (`ExamSession.lastSequence`): the first request uses the next number. */
  lastSequence: number;
}

export const SAVE_DELAY_MS = 1200;
export const RETRY_BASE_MS = 2000;
export const RETRY_MAX_MS = 30_000;
/** How long after the deadline a pending retry may wait at the most: well inside the API's grace (10 seconds unless set). */
export const DEADLINE_MARGIN_MS = 2000;
/** How often in a row the number may be found used before saving gives up until asked again. */
export const MAX_CATCH_UPS = 3;

export class SequencedAutosave {
  private readonly waiting = new Map<string, AnswerEntry>();
  private sending: SequencedRequest | null = null;
  private running: Promise<boolean> | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** The delay of a pending backoff or `Retry-After`; `null` when none is pending. */
  private waitMs: number | null = null;
  private failures = 0;
  private closed = false;
  private blocked = false;
  private paused = false;
  private rerun = false;
  private catchUps = 0;
  private next: number;
  /** What the school held for a question when this phone last read it or had a save confirmed (fingerprints). */
  private readonly base = new Map<string, string>();
  /** What this phone has sent for a question without a confirmation: it may or may not have arrived. */
  private readonly unconfirmed = new Map<string, Set<string>>();

  constructor(private readonly deps: AutosaveDeps) {
    this.next = deps.lastSequence + 1;
  }

  /** A page of the paper was read: what the school holds for each of its questions (an absent answer is "none"). */
  noteRead(questionIds: readonly string[], answers: readonly { questionId: string; answer: QuizAnswer }[]): void {
    const held = new Map(answers.map((entry) => [entry.questionId, entry.answer]));
    for (const id of questionIds) this.base.set(id, fingerprint(held.get(id)));
  }

  /** The newest answer of a question; it replaces one that was not sent yet. */
  set(entry: AnswerEntry): void {
    if (this.closed) return;
    this.waiting.set(entry.questionId, entry);
    if (this.blocked) return;
    // While a request waits for its answer (or its retry), the new one follows it.
    if (!this.sending) {
      this.deps.onStatus('pending');
      this.schedule(SAVE_DELAY_MS);
    }
  }

  unsaved(): boolean {
    return !this.closed && (this.sending !== null || this.waiting.size > 0);
  }

  isClosed(): boolean {
    return this.closed;
  }

  /** The questions whose answer has not been confirmed by the API yet. */
  unsavedQuestionIds(): string[] {
    return [...new Set([...(this.sending?.answers.map((entry) => entry.questionId) ?? []), ...this.waiting.keys()])];
  }

  /** The attempt is over (handed in or ended): forget what is left and send nothing more. */
  discard(): void {
    this.closed = true;
    this.clear();
    this.waitMs = null;
    this.sending = null;
    this.waiting.clear();
  }

  /**
   * Sends everything now; `false` when something could not be saved (it stays here). While a backoff or `Retry-After` is pending
   * it is left alone, unless `now` is asked for (the student hands in, leaves or asks to save; the time is about to end).
   */
  async flush(options?: { now?: boolean }): Promise<boolean> {
    if (this.blocked) return false;
    if (this.waitMs !== null && !options?.now) return !this.closed && !this.unsaved();
    this.clear();
    while (this.unsaved()) {
      if (!(await this.pump())) return false;
    }
    return !this.closed;
  }

  /** Resolves when no request is in flight. */
  async settle(): Promise<void> {
    await this.running?.catch(() => undefined);
  }

  /** Send nothing until `release` or `reopen` (another device holds the attempt, or the student is handing in). */
  hold(): void {
    this.blocked = true;
    this.clear();
  }

  release(): void {
    if (this.closed || !this.blocked) return;
    this.blocked = false;
    this.arm();
  }

  /** The screen is hidden or going away: send what waits once and keep no timer running. */
  suspend(): void {
    this.paused = true;
    this.clear();
    if (this.unsaved() && !this.blocked && this.waitMs === null) void this.pump();
  }

  resume(): void {
    this.paused = false;
    // A timer that is already running (a backoff, a Retry-After, the typing pause) is left as it is.
    if (this.timer === null) this.arm();
  }

  /**
   * This device took the attempt back (a new start). `server` holds what the school has now for the questions of the pages read
   * again after that start. An answer that waited here is sent only if the school's side has not changed since this phone last
   * knew it; otherwise it is dropped, and the question ids are returned so that the student can be told. A question that could
   * not be read again is dropped too: nothing is ever sent over an answer that was not looked at.
   */
  reopen(lastSequence: number, server: ReadonlyMap<string, QuizAnswer | undefined>): string[] {
    if (this.closed) return [];
    const mine = new Map((this.sending?.answers ?? []).map((entry) => [entry.questionId, entry]));
    for (const [id, entry] of this.waiting) mine.set(id, entry);
    this.sending = null;
    this.waiting.clear();
    const replaced: string[] = [];
    for (const [id, entry] of mine) {
      const held = server.has(id) ? fingerprint(server.get(id)) : null;
      if (held !== null && held === fingerprint(entry.answer)) continue; // it is there already
      if (held !== null && (this.base.get(id) === held || this.unconfirmed.get(id)?.has(held))) this.waiting.set(id, entry);
      else replaced.push(id);
    }
    for (const [id, answer] of server) {
      this.base.set(id, fingerprint(answer));
      this.unconfirmed.delete(id);
    }
    this.blocked = false;
    this.failures = 0;
    this.waitMs = null;
    this.catchUps = 0;
    this.next = Math.max(this.next, lastSequence + 1);
    if (this.unsaved()) {
      this.deps.onStatus('pending');
      this.schedule(0);
    } else {
      this.deps.onStatus('idle');
    }
    return replaced;
  }

  private arm(): void {
    if (!this.unsaved() || this.running) return;
    if (this.waitMs !== null) this.waitMs = this.beforeTheEnd(this.waitMs);
    this.schedule(this.waitMs ?? SAVE_DELAY_MS);
  }

  private beforeTheEnd(ms: number): number {
    const left = this.deps.timeLeftMs?.() ?? null;
    return left === null ? ms : Math.min(ms, left + DEADLINE_MARGIN_MS);
  }

  private clear(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }

  private schedule(ms: number): void {
    this.clear();
    if (this.paused || this.closed || this.blocked) return;
    this.timer = setTimeout(() => {
      this.timer = null;
      void this.pump();
    }, ms);
  }

  private pump(): Promise<boolean> {
    this.running ??= this.once().finally(() => {
      this.running = null;
      // Asked for from inside a run (the number was used): the next run starts when this one is over.
      if (this.rerun) {
        this.rerun = false;
        this.schedule(0);
      }
    });
    return this.running;
  }

  private async once(): Promise<boolean> {
    this.clear();
    if (this.closed || this.blocked) return false;
    this.waitMs = null;
    if (!this.sending) {
      if (this.waiting.size === 0) return true;
      this.sending = { sequence: this.next, answers: [...this.waiting.values()] };
      this.waiting.clear();
    }
    this.deps.onStatus('saving');
    const request = this.sending;
    for (const entry of request.answers) {
      const values = this.unconfirmed.get(entry.questionId) ?? new Set<string>();
      this.unconfirmed.set(entry.questionId, values.add(fingerprint(entry.answer)));
    }
    try {
      const saved = await this.deps.send(request);
      // Discarded while the request was on its way: nothing more to keep.
      if (this.closed) return false;
      this.failures = 0;
      if (saved.replayed) {
        // The number was used, perhaps not by us: never "saved". The same answers go again above it (newer edits win).
        this.next = Math.max(this.next, saved.lastSequence, request.sequence) + 1;
        this.requeue(request);
        this.deps.onSaved(saved);
        this.catchUps += 1;
        if (this.catchUps > MAX_CATCH_UPS) {
          this.catchUps = 0;
          this.deps.onStatus('failed');
          return false;
        }
        this.deps.onStatus('pending');
        this.rerun = true;
        return true;
      }
      this.catchUps = 0;
      this.sending = null;
      this.next = Math.max(this.next, request.sequence + 1, saved.lastSequence + 1);
      for (const entry of request.answers) {
        this.base.set(entry.questionId, fingerprint(entry.answer));
        this.unconfirmed.delete(entry.questionId);
      }
      this.deps.onSaved(saved);
      if (this.waiting.size > 0) {
        this.deps.onStatus('pending');
        this.schedule(SAVE_DELAY_MS);
      } else {
        this.deps.onStatus('saved');
      }
      return true;
    } catch (error) {
      if (this.closed) return false;
      const failure = this.deps.classify(error);
      if (failure.kind === 'closed') {
        this.discard();
        this.deps.onStatus('closed');
        this.deps.onClosed(failure.unavailable === true);
      } else if (failure.kind === 'device') {
        // Nothing is lost: the answers stay here until this device holds the attempt again.
        this.blocked = true;
        this.deps.onStatus('device');
        this.deps.onDeviceChanged();
      } else if (failure.kind === 'rejected') {
        // The API refused this request (for example the network): a later request may carry these answers.
        this.requeue(request);
        this.deps.onStatus('failed', failure.message);
      } else {
        this.failures += 1;
        this.deps.onStatus('retrying');
        this.waitMs = this.beforeTheEnd(failure.afterMs ?? Math.min(RETRY_BASE_MS * 2 ** (this.failures - 1), RETRY_MAX_MS));
        this.schedule(this.waitMs);
      }
      return false;
    }
  }

  /** The answers of a request that did not count go back to what waits; an edit made since replaces them. */
  private requeue(request: SequencedRequest): void {
    for (const entry of request.answers) if (!this.waiting.has(entry.questionId)) this.waiting.set(entry.questionId, entry);
    this.sending = null;
  }
}
