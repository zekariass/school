import type { AnswerEntry } from "@/lib/quizzes/student/types";
import type { QuizAnswer } from "@/lib/quizzes/types";

import { fingerprint } from "./fingerprint";
import type { ExamSaved } from "./types";

/**
 * Saving a running exam to the API, and nowhere else. What is not saved yet lives in this object, in memory (never in browser
 * storage: neither the paper nor a child's answers are kept on the computer), is sent again when the connection is back, and
 * is lost only if the page is closed first.
 *
 * Every request carries a **sequence** that grows with each new request of the attempt. The rules:
 * - one request at a time, in order;
 * - a request that did not get a definitive answer is sent again **unchanged, with the same sequence**: the API applies a
 *   sequence once, so the retry of a request that had arrived is harmless, and newer answers wait for the next sequence;
 * - an answer `replayed` says only that the number was already used, not by whom (our own sending that had arrived, or another
 *   tab or device). It is never counted as saved: the school's answers are read first, what the school has changed since this
 *   screen last knew it is left alone, and the rest goes again under the next number (a few times at most);
 * - a pending backoff or `Retry-After` is kept, but near the end of the exam it is cut so that a retry still arrives before the
 *   deadline (the grace after it may be nothing), with a shortest gap so that the last seconds are no burst of requests;
 * - signed out (401), the answers are kept and sent again slowly, so that they go once the same student signs in again;
 *   somebody else's sign-in (`exam.attempt_changed`) ends the saving;
 * - the attempt being over ends the saving; another device holding the attempt stops it until this one takes it back, and then
 *   only answers the school's side has not changed meanwhile are sent.
 */
export type SaveStatus = "idle" | "pending" | "saving" | "saved" | "retrying" | "failed" | "closed" | "device" | "signedOut";

export type SaveFailure =
  | { kind: "retry"; afterMs?: number }
  /** `unavailable`: the exam is no longer there for this student (404), which is not the same as time being over. */
  | { kind: "closed"; unavailable?: boolean }
  | { kind: "device" }
  /** Nobody is signed in: keep the answers and try again, slowly. */
  | { kind: "signedOut" }
  /** Somebody else is signed in: nothing more is sent. */
  | { kind: "changed" }
  | { kind: "rejected"; message: string };

export interface SequencedRequest {
  sequence: number;
  answers: AnswerEntry[];
}

/** What the school holds for a question now (`undefined`: nothing). A question absent from the map could not be looked at. */
export type SchoolAnswers = ReadonlyMap<string, QuizAnswer | undefined>;

export interface AutosaveDeps {
  send: (request: SequencedRequest) => Promise<ExamSaved>;
  /** Reads what the school holds for these questions, after an answer `replayed`. */
  readSchool: (questionIds: string[]) => Promise<SchoolAnswers>;
  classify: (error: unknown) => SaveFailure;
  onStatus: (status: SaveStatus, message?: string) => void;
  /** The server's clock came with an answer. */
  onSaved: (saved: ExamSaved) => void;
  /** Answers of this screen were dropped because the school holds something else now: show the school's. */
  onReplaced: (questionIds: string[], school: SchoolAnswers) => void;
  onClosed: (unavailable: boolean) => void;
  onDeviceChanged: () => void;
  onSignedOut: () => void;
  onAttemptChanged: () => void;
  /** The time left before the deadline, in milliseconds (the server's clock); `null` without a deadline. */
  timeLeftMs?: () => number | null;
  /** The last sequence the API applied (`ExamSession.lastSequence`): the first request uses the next number. */
  lastSequence: number;
}

export const SAVE_DELAY_MS = 1200;
export const RETRY_BASE_MS = 2000;
export const RETRY_MAX_MS = 30_000;
/** The first retry while signed out; it grows to `RETRY_MAX_MS`. */
export const SIGNED_OUT_RETRY_MS = 5000;
/** A retry is due at least this long before the deadline. */
export const DEADLINE_MARGIN_MS = 2000;
/** The shortest gap between retries in the last seconds. */
export const MIN_RETRY_GAP_MS = 500;
/** The gap between retries once the time is over (the exam may allow a grace). */
export const AFTER_DEADLINE_GAP_MS = 2000;
/** How often in a row the number may be found used before saving gives up until asked again. */
export const MAX_CATCH_UPS = 3;
/** Typing without a pause is still saved this often. */
export const MAX_PENDING_MS = 10_000;
/** In the last moments an answer is sent at once, without waiting for a pause. */
export const URGENT_MS = 5000;
/** How often a hidden screen retries before it waits for the student to come back. */
export const DETACHED_MAX_FAILURES = 20;

export class SequencedAutosave {
  private readonly waiting = new Map<string, AnswerEntry>();
  private sending: SequencedRequest | null = null;
  private running: Promise<boolean> | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** Bounds how long a pause in typing is waited for. */
  private cap: ReturnType<typeof setTimeout> | null = null;
  /** The delay of a pending backoff or `Retry-After`; `null` when none is pending. */
  private waitMs: number | null = null;
  private failures = 0;
  private closed = false;
  private blocked = false;
  /** The screen is not shown: keep trying, but give up quietly once the time is over or it keeps failing. */
  private detached = false;
  private rerun = false;
  private catchUps = 0;
  /** A number was found used: the school's answers are read before anything is sent again. */
  private mustLook = false;
  /** The last answer from the API was a 401. */
  private signedOut = false;
  private next: number;
  /** What the school held for a question when this screen last read it or had a save confirmed (fingerprints). */
  private readonly base = new Map<string, string>();
  /** What this screen has sent for a question without a confirmation: it may or may not have arrived. */
  private readonly unconfirmed = new Map<string, Set<string>>();

  constructor(private readonly deps: AutosaveDeps) {
    this.next = deps.lastSequence + 1;
  }

  /** A page of the paper is shown: what the school holds for each of its questions (an absent answer is "none"). */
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
    if (!this.sending && this.waitMs === null) {
      this.deps.onStatus("pending");
      const left = this.deps.timeLeftMs?.() ?? null;
      this.schedule(left !== null && left <= URGENT_MS ? 0 : SAVE_DELAY_MS);
      this.cap ??= setTimeout(() => {
        this.cap = null;
        void this.pump();
      }, MAX_PENDING_MS);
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

  /** The attempt is over (handed in or ended), or the student leaves: forget what is left and send nothing more. */
  discard(): void {
    this.closed = true;
    this.clear();
    this.waitMs = null;
    this.sending = null;
    this.waiting.clear();
  }

  /**
   * Sends everything now; `false` when something could not be saved (it stays here). While a backoff or `Retry-After` is
   * pending it is left alone, unless `now` is asked for (the student hands in, leaves or asks to save; the time is ending).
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

  /**
   * The screen is hidden by a move inside the app (it may come back): send what waits at once and go on trying while the exam
   * runs. Nothing is retried for ever by a screen nobody sees.
   */
  detach(): void {
    this.detached = true;
    if (this.unsaved() && !this.blocked) {
      this.clear();
      void this.pump();
    }
  }

  /** The screen is shown (again). A timer that is already running (a backoff, a Retry-After, the typing pause) stays. */
  resume(): void {
    this.detached = false;
    if (this.timer === null) this.arm();
  }

  /**
   * This browser took the attempt back (a new start). `school` holds what the school has now for the questions of the pages
   * read again after that start. An answer that waited here is sent only if the school's side has not changed since this screen
   * last knew it; otherwise it is dropped, and the question ids are returned so that the student can be told. A question that
   * could not be read again is dropped too: nothing is ever sent over an answer that was not looked at.
   */
  reopen(lastSequence: number, school: SchoolAnswers): string[] {
    if (this.closed) return [];
    if (this.sending) this.requeue(this.sending);
    const replaced = this.reconcile(school);
    this.blocked = false;
    this.mustLook = false;
    this.failures = 0;
    this.waitMs = null;
    this.catchUps = 0;
    this.next = Math.max(this.next, lastSequence + 1);
    if (this.unsaved()) {
      this.deps.onStatus("pending");
      this.schedule(0);
    } else {
      this.deps.onStatus("idle");
    }
    return replaced;
  }

  /** Drops from what waits whatever is there already or was changed on the school's side; returns the latter. */
  private reconcile(school: SchoolAnswers): string[] {
    const replaced: string[] = [];
    for (const [id, entry] of [...this.waiting]) {
      const held = school.has(id) ? fingerprint(school.get(id)) : null;
      if (held !== null && held === fingerprint(entry.answer)) {
        this.waiting.delete(id);
      } else if (held === null || !(this.base.get(id) === held || this.unconfirmed.get(id)?.has(held))) {
        this.waiting.delete(id);
        replaced.push(id);
      }
    }
    for (const [id, answer] of school) {
      this.base.set(id, fingerprint(answer));
      this.unconfirmed.delete(id);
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
    if (left === null) return ms;
    if (left <= 0) return Math.min(ms, AFTER_DEADLINE_GAP_MS);
    return Math.min(ms, Math.max(MIN_RETRY_GAP_MS, left - DEADLINE_MARGIN_MS));
  }

  private clear(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    if (this.cap !== null) clearTimeout(this.cap);
    this.cap = null;
  }

  private schedule(ms: number): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
    if (this.closed || this.blocked) return;
    // Waiting for the student to sign in again is not given up before the time is over.
    if (this.detached && this.failures > 0 && (this.deps.timeLeftMs?.() === 0 || (!this.signedOut && this.failures > DETACHED_MAX_FAILURES))) return;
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
    if (!this.sending && this.mustLook) {
      try {
        const school = await this.deps.readSchool([...this.waiting.keys()]);
        if (this.closed || this.blocked) return false;
        this.mustLook = false;
        const replaced = this.reconcile(school);
        if (replaced.length > 0) this.deps.onReplaced(replaced, school);
        if (this.waiting.size === 0) {
          // Not the replayed answer but the read says it: the school holds what is shown here.
          this.catchUps = 0;
          this.failures = 0;
          this.deps.onStatus("saved");
          return true;
        }
      } catch (error) {
        return this.refused(error, null);
      }
    }
    if (!this.sending) {
      if (this.waiting.size === 0) return true;
      this.sending = { sequence: this.next, answers: [...this.waiting.values()] };
      this.waiting.clear();
    }
    this.deps.onStatus("saving");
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
      this.signedOut = false;
      if (saved.replayed) {
        // The number was used, perhaps not by us: never "saved". Look first, then send above it (newer edits win).
        this.next = Math.max(this.next, saved.lastSequence, request.sequence) + 1;
        this.requeue(request);
        this.mustLook = true;
        this.deps.onSaved(saved);
        this.catchUps += 1;
        if (this.catchUps > MAX_CATCH_UPS) {
          this.catchUps = 0;
          this.deps.onStatus("failed");
          return false;
        }
        this.deps.onStatus("pending");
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
        this.deps.onStatus("pending");
        this.schedule(SAVE_DELAY_MS);
      } else {
        this.deps.onStatus("saved");
      }
      return true;
    } catch (error) {
      return this.refused(error, request);
    }
  }

  private refused(error: unknown, request: SequencedRequest | null): false {
    if (this.closed) return false;
    const failure = this.deps.classify(error);
    this.signedOut = failure.kind === "signedOut";
    if (failure.kind === "changed") {
      this.discard();
      this.deps.onStatus("closed");
      this.deps.onAttemptChanged();
    } else if (failure.kind === "signedOut") {
      // Nothing was written: the same request goes again, with the same number.
      this.failures += 1;
      this.deps.onStatus("signedOut");
      this.deps.onSignedOut();
      const slow = Math.min(SIGNED_OUT_RETRY_MS * 2 ** (this.failures - 1), RETRY_MAX_MS);
      this.waitMs = this.deps.timeLeftMs?.() === 0 ? RETRY_MAX_MS : this.beforeTheEnd(slow);
      this.clear();
      this.schedule(this.waitMs);
    } else if (failure.kind === "closed") {
      this.discard();
      this.deps.onStatus("closed");
      this.deps.onClosed(failure.unavailable === true);
    } else if (failure.kind === "device") {
      // Nothing is lost: the answers stay here until this browser holds the attempt again.
      this.blocked = true;
      this.deps.onStatus("device");
      this.deps.onDeviceChanged();
    } else if (failure.kind === "rejected") {
      // The API refused this request (for example the network): a later request may carry these answers.
      if (request) this.requeue(request);
      this.deps.onStatus("failed", failure.message);
    } else {
      this.failures += 1;
      this.deps.onStatus("retrying");
      this.waitMs = this.beforeTheEnd(failure.afterMs ?? Math.min(RETRY_BASE_MS * 2 ** (this.failures - 1), RETRY_MAX_MS));
      // Nothing set earlier may send before the wait is over.
      this.clear();
      this.schedule(this.waitMs);
    }
    return false;
  }

  /** The answers of a request that did not count go back to what waits; an edit made since replaces them. */
  private requeue(request: SequencedRequest): void {
    for (const entry of request.answers) if (!this.waiting.has(entry.questionId)) this.waiting.set(entry.questionId, entry);
    this.sending = null;
  }
}
