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
 *   device). It is never counted as saved by itself: the school's answers to the waiting questions are read first. What is there
 *   already is saved; what the school's side changed meanwhile stays as the school has it (the student is told); only the rest
 *   goes again under the next number (a few times at most). A read that fails sends nothing;
 * - a pending backoff or `Retry-After` is kept: coming back to the app or to the network does not send earlier; but it never
 *   runs past the end of the exam: the grace after the deadline is the school's choice (it may be none) and the phone does not
 *   know it, so a retry is cut to go out a margin before the deadline, and a request without an answer is given up in time for
 *   that;
 * - the attempt being over ends the saving; another device holding the attempt stops it until this device takes it back, and
 *   then only answers the school's side has not changed meanwhile are sent; an attempt that is no longer this screen's
 *   (`exam.attempt_changed`) ends the saving for good.
 */
export type SaveStatus = 'idle' | 'pending' | 'saving' | 'saved' | 'retrying' | 'failed' | 'closed' | 'device';

export type SaveFailure =
  | { kind: 'retry'; afterMs?: number }
  /** `unavailable`: the exam is no longer there for this student (404), which is not the same as time being over. */
  | { kind: 'closed'; unavailable?: boolean }
  | { kind: 'device' }
  /** The attempt is no longer this screen's (`exam.attempt_changed`): nothing more is sent. */
  | { kind: 'changed' }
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
  onAttemptChanged: () => void;
  /** What the school holds now for these questions (and any others read with them); an absent answer is "none". */
  read: (questionIds: string[]) => Promise<ReadonlyMap<string, QuizAnswer | undefined>>;
  /**
   * The school's answers were looked at after a `replayed`. `school` holds those of the questions with nothing left to send, so
   * the screen can show them; `replaced` names the questions whose waiting answer gave way to the school's.
   */
  onChecked: (school: ReadonlyMap<string, QuizAnswer | undefined>, replaced: string[]) => void;
  /** The time left before the deadline, in milliseconds (the server's clock); `null` without a deadline. */
  timeLeftMs?: () => number | null;
  /** The last sequence the API applied (`ExamSession.lastSequence`): the first request uses the next number. */
  lastSequence: number;
}

export const SAVE_DELAY_MS = 1200;
export const RETRY_BASE_MS = 2000;
export const RETRY_MAX_MS = 30_000;
/** A pending retry goes out this long before the deadline; after the deadline it is also the longest wait between two. */
export const DEADLINE_MARGIN_MS = 2000;
/** The shortest wait that the nearness of the deadline cuts a retry to: never a tight loop of requests. */
export const MIN_RETRY_MS = 1000;
/** How often in a row the number may be found used before saving gives up until asked again. */
export const MAX_CATCH_UPS = 3;
/** How long a save, or the look at the school's answers, is waited for; less near the end of the exam. */
export const REQUEST_LIMIT_MS = 15_000;

const TOO_LONG = Symbol('no answer in time');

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
  /** A number was found used: nothing is sent until the school's answers to the waiting questions have been looked at. */
  private unchecked = false;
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
    // While a request waits for its answer (or a retry is pending), the new one follows it.
    if (!this.sending && this.waitMs === null) {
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
    if (this.sending) this.requeue(this.sending);
    const replaced = this.compare(server);
    this.unchecked = false;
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

  /**
   * Compares what waits with what the school holds now, and leaves waiting only what may be sent over it: an answer whose
   * question the school still holds as this phone last knew it, or as this phone itself had sent it. What is there already is
   * dropped; anything else, including a question that could not be looked at, is dropped and returned.
   */
  private compare(school: ReadonlyMap<string, QuizAnswer | undefined>): string[] {
    const replaced: string[] = [];
    for (const [id, entry] of [...this.waiting]) {
      const held = school.has(id) ? fingerprint(school.get(id)) : null;
      const there = held === fingerprint(entry.answer);
      if (!there && held !== null && (this.base.get(id) === held || this.unconfirmed.get(id)?.has(held))) continue;
      this.waiting.delete(id);
      if (!there) replaced.push(id);
    }
    for (const [id, answer] of school) {
      this.base.set(id, fingerprint(answer));
      this.unconfirmed.delete(id);
    }
    return replaced;
  }

  /** After a `replayed`: reads the school's answers and compares. `false` when saving was stopped meanwhile. */
  private async check(): Promise<boolean> {
    const school = new Map<string, QuizAnswer | undefined>();
    const asked = new Set<string>();
    // A question answered while the read was on its way is read as well.
    for (let ids = [...this.waiting.keys()]; ids.length > 0; ids = [...this.waiting.keys()].filter((id) => !asked.has(id))) {
      for (const id of ids) asked.add(id);
      for (const [id, answer] of await this.inTime(this.deps.read(ids))) school.set(id, answer);
      if (this.closed || this.blocked) return false;
    }
    const replaced = this.compare(school);
    this.unchecked = false;
    this.failures = 0;
    this.deps.onChecked(new Map([...school].filter(([id]) => !this.waiting.has(id))), replaced);
    if (this.waiting.size === 0) {
      this.catchUps = 0;
      this.deps.onStatus(replaced.length > 0 ? 'idle' : 'saved');
    }
    return true;
  }

  /**
   * Waits for an answer, but not so long that no retry would fit before the deadline. A request given up here may still arrive:
   * a save keeps its number, which the API applies once.
   */
  private async inTime<T>(request: Promise<T>): Promise<T> {
    const left = this.deps.timeLeftMs?.() ?? null;
    const ms = left === null ? REQUEST_LIMIT_MS : Math.min(REQUEST_LIMIT_MS, Math.max(left - DEADLINE_MARGIN_MS, DEADLINE_MARGIN_MS));
    let limit: ReturnType<typeof setTimeout> | undefined;
    const tooLong = new Promise<never>((_, reject) => {
      limit = setTimeout(() => reject(TOO_LONG), ms);
    });
    try {
      return await Promise.race([request, tooLong]);
    } finally {
      clearTimeout(limit);
    }
  }

  private arm(): void {
    if (!this.unsaved() || this.running) return;
    if (this.waitMs !== null) this.waitMs = this.beforeTheEnd(this.waitMs);
    this.schedule(this.waitMs ?? SAVE_DELAY_MS);
  }

  private beforeTheEnd(ms: number): number {
    const left = this.deps.timeLeftMs?.() ?? null;
    if (left === null) return ms;
    // Past the deadline only the grace is left, however long it is: ask again soon.
    if (left <= 0) return Math.min(ms, DEADLINE_MARGIN_MS);
    return Math.min(ms, Math.max(left - DEADLINE_MARGIN_MS, MIN_RETRY_MS));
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
    let request: SequencedRequest | null = null;
    try {
      if (this.unchecked) {
        this.deps.onStatus('saving');
        if (!(await this.check())) return false;
      }
      if (!this.sending) {
        if (this.waiting.size === 0) return true;
        this.sending = { sequence: this.next, answers: [...this.waiting.values()] };
        this.waiting.clear();
      }
      this.deps.onStatus('saving');
      request = this.sending;
      for (const entry of request.answers) {
        const values = this.unconfirmed.get(entry.questionId) ?? new Set<string>();
        this.unconfirmed.set(entry.questionId, values.add(fingerprint(entry.answer)));
      }
      const saved = await this.inTime(this.deps.send(request));
      // Discarded while the request was on its way: nothing more to keep.
      if (this.closed) return false;
      this.failures = 0;
      if (saved.replayed) {
        // The number was used, perhaps not by us: never "saved". The answers wait (newer edits win) until the school's have
        // been looked at, and what may still be sent then goes above the number.
        this.next = Math.max(this.next, saved.lastSequence, request.sequence) + 1;
        this.requeue(request);
        this.unchecked = true;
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
      const failure: SaveFailure = error === TOO_LONG ? { kind: 'retry' } : this.deps.classify(error);
      if (failure.kind === 'changed') {
        this.discard();
        this.deps.onStatus('closed');
        this.deps.onAttemptChanged();
      } else if (failure.kind === 'closed') {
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
        if (request) this.requeue(request);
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
