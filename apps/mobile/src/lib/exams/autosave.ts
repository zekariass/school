import type { AnswerEntry } from '@/lib/quizzes/types';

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
 * - an answer `replayed` means "your request was our retry of one that had arrived" only if it **was** a retry and the
 *   attempt stands exactly at its number. Otherwise (the number is above ours, or a first sending is called a replay) somebody
 *   else used it (another device, an older session): nothing of ours was written, so the same answers go again above it (a few
 *   times at most);
 * - the attempt being over ends the saving; another device holding the attempt stops it until this device takes it back.
 */
export type SaveStatus = 'idle' | 'pending' | 'saving' | 'saved' | 'retrying' | 'failed' | 'closed' | 'device';

export type SaveFailure = { kind: 'retry'; afterMs?: number } | { kind: 'closed' } | { kind: 'device' } | { kind: 'rejected'; message: string };

export interface SequencedRequest {
  sequence: number;
  answers: AnswerEntry[];
}

export interface AutosaveDeps {
  send: (request: SequencedRequest) => Promise<ExamSaved>;
  classify: (error: unknown) => SaveFailure;
  onStatus: (status: SaveStatus, message?: string) => void;
  onSaved: (saved: ExamSaved) => void;
  onClosed: () => void;
  onDeviceChanged: () => void;
  /** The last sequence the API applied (`ExamSession.lastSequence`): the first request uses the next number. */
  lastSequence: number;
}

export const SAVE_DELAY_MS = 1200;
export const RETRY_BASE_MS = 2000;
export const RETRY_MAX_MS = 30_000;
/** How often in a row the attempt may be found ahead of us before saving gives up until asked again. */
export const MAX_CATCH_UPS = 3;

export class SequencedAutosave {
  private readonly waiting = new Map<string, AnswerEntry>();
  private sending: SequencedRequest | null = null;
  private running: Promise<boolean> | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private failures = 0;
  private closed = false;
  private blocked = false;
  private paused = false;
  private rerun = false;
  /** The request in flight has been sent before (it may have arrived). */
  private resent = false;
  private catchUps = 0;
  private next: number;

  constructor(private readonly deps: AutosaveDeps) {
    this.next = deps.lastSequence + 1;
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

  /** The questions whose answer has not been confirmed by the API yet. */
  unsavedQuestionIds(): string[] {
    return [...new Set([...(this.sending?.answers.map((entry) => entry.questionId) ?? []), ...this.waiting.keys()])];
  }

  /** The attempt is over (handed in or ended): forget what is left and send nothing more. */
  discard(): void {
    this.closed = true;
    this.clear();
    this.sending = null;
    this.waiting.clear();
  }

  /** What would be sent next (for tests and for a reader of the state): the sequence in flight, else the next one. */
  sequence(): number {
    return this.sending ? this.sending.sequence : this.next;
  }

  /** Sends everything now; `false` when something could not be saved (it stays here). */
  async flush(): Promise<boolean> {
    this.clear();
    if (this.blocked) return false;
    while (this.unsaved()) {
      if (!(await this.pump())) return false;
    }
    return !this.closed;
  }

  /** The screen is hidden or going away: send what waits once and keep no timer running. */
  suspend(): void {
    this.paused = true;
    this.clear();
    if (this.unsaved() && !this.blocked) void this.pump();
  }

  resume(): void {
    this.paused = false;
    if (this.unsaved() && !this.running && !this.blocked) this.schedule(SAVE_DELAY_MS);
  }

  /** This device took the attempt back (a new start): saving goes on, from the sequence the API reports. */
  reopen(lastSequence: number): void {
    if (this.closed) return;
    this.blocked = false;
    this.failures = 0;
    this.next = Math.max(this.next, lastSequence + 1);
    // The request that was refused was not applied: it goes again, above whatever the API has applied meanwhile.
    if (this.sending && this.sending.sequence <= lastSequence) {
      this.sending = { ...this.sending, sequence: this.next };
      this.resent = false;
    }
    if (this.unsaved()) {
      this.deps.onStatus('pending');
      this.schedule(0);
    } else {
      this.deps.onStatus('idle');
    }
  }

  private clear(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }

  private schedule(ms: number): void {
    this.clear();
    if (this.paused || this.closed || this.blocked) return;
    this.timer = setTimeout(() => void this.pump(), ms);
  }

  private pump(): Promise<boolean> {
    this.running ??= this.once().finally(() => {
      this.running = null;
      // Asked for from inside a run (the attempt was ahead of us): the next run starts when this one is over.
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
    if (!this.sending) {
      if (this.waiting.size === 0) return true;
      this.sending = { sequence: this.next, answers: [...this.waiting.values()] };
      this.resent = false;
      this.waiting.clear();
    }
    this.deps.onStatus('saving');
    const request = this.sending;
    const retried = this.resent;
    this.resent = true;
    try {
      const saved = await this.deps.send(request);
      this.failures = 0;
      if (saved.replayed && (!retried || saved.lastSequence > request.sequence)) {
        // The attempt is ahead of us: nothing was written. Send the same answers again above that number (newer edits win).
        this.next = Math.max(this.next, saved.lastSequence, request.sequence) + 1;
        for (const entry of request.answers) if (!this.waiting.has(entry.questionId)) this.waiting.set(entry.questionId, entry);
        this.sending = null;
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
      this.deps.onSaved(saved);
      if (this.waiting.size > 0) {
        this.deps.onStatus('pending');
        this.schedule(SAVE_DELAY_MS);
      } else {
        this.deps.onStatus('saved');
      }
      return true;
    } catch (error) {
      const failure = this.deps.classify(error);
      if (failure.kind === 'closed') {
        this.closed = true;
        this.sending = null;
        this.waiting.clear();
        this.deps.onStatus('closed');
        this.deps.onClosed();
      } else if (failure.kind === 'device') {
        // Nothing is lost: the answers stay here until this device holds the attempt again.
        this.blocked = true;
        this.deps.onStatus('device');
        this.deps.onDeviceChanged();
      } else if (failure.kind === 'rejected') {
        // The API refused this request (for example the network): it did not apply it, so a later request may carry these answers.
        for (const entry of request.answers) if (!this.waiting.has(entry.questionId)) this.waiting.set(entry.questionId, entry);
        this.sending = null;
        this.deps.onStatus('failed', failure.message);
      } else {
        this.failures += 1;
        this.deps.onStatus('retrying');
        this.schedule(failure.afterMs ?? Math.min(RETRY_BASE_MS * 2 ** (this.failures - 1), RETRY_MAX_MS));
      }
      return false;
    }
  }
}
