import type { AnswerEntry, SavedAnswers, SaveRequest } from './types';

/**
 * Saving a running attempt to the API, and nowhere else: what is not saved yet lives in this object, in memory.
 * - one request at a time (the API asks for it);
 * - a request that did not get a definitive answer is sent again unchanged, with the same `clientOpId`, before anything newer;
 * - the attempt being closed ends the saving; a refusal keeps the answers and stops until the student changes something.
 */
export type SaveStatus = 'idle' | 'pending' | 'saving' | 'saved' | 'retrying' | 'failed' | 'closed';

export type SaveFailure = { kind: 'retry'; afterMs?: number } | { kind: 'closed' } | { kind: 'rejected'; message: string };

export interface AutosaveDeps {
  send: (request: SaveRequest) => Promise<SavedAnswers>;
  classify: (error: unknown) => SaveFailure;
  newOpId: () => string;
  onStatus: (status: SaveStatus, message?: string) => void;
  onSaved: (saved: SavedAnswers) => void;
  onClosed: () => void;
}

export const SAVE_DELAY_MS = 1200;
export const RETRY_BASE_MS = 2000;
export const RETRY_MAX_MS = 30_000;

export class Autosave {
  private readonly waiting = new Map<string, AnswerEntry>();
  private sending: SaveRequest | null = null;
  private running: Promise<boolean> | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private failures = 0;
  private closed = false;
  private paused = false;

  constructor(private readonly deps: AutosaveDeps) {}

  /** The newest answer of a question; it replaces one that was not sent yet. */
  set(entry: AnswerEntry): void {
    if (this.closed) return;
    this.waiting.set(entry.questionId, entry);
    // While a request waits for its answer (or its retry), the new one follows it.
    if (!this.sending) {
      this.deps.onStatus('pending');
      this.schedule(SAVE_DELAY_MS);
    }
  }

  unsaved(): boolean {
    return !this.closed && (this.sending !== null || this.waiting.size > 0);
  }

  /** Sends everything now; `false` when something could not be saved (it stays here). */
  async flush(): Promise<boolean> {
    this.clear();
    while (this.unsaved()) {
      if (!(await this.pump())) return false;
    }
    return !this.closed;
  }

  /** The screen went away (or is hidden): send what waits once, and keep no timer running. */
  suspend(): void {
    this.paused = true;
    this.clear();
    if (this.unsaved()) void this.pump();
  }

  resume(): void {
    this.paused = false;
    if (this.unsaved() && !this.running) this.schedule(SAVE_DELAY_MS);
  }

  private clear(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }

  private schedule(ms: number): void {
    this.clear();
    if (this.paused || this.closed) return;
    this.timer = setTimeout(() => void this.pump(), ms);
  }

  private pump(): Promise<boolean> {
    this.running ??= this.once().finally(() => {
      this.running = null;
    });
    return this.running;
  }

  private async once(): Promise<boolean> {
    this.clear();
    if (this.closed) return false;
    if (!this.sending) {
      if (this.waiting.size === 0) return true;
      this.sending = { clientOpId: this.deps.newOpId(), answers: [...this.waiting.values()] };
      this.waiting.clear();
    }
    this.deps.onStatus('saving');
    try {
      const saved = await this.deps.send(this.sending);
      this.sending = null;
      this.failures = 0;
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
      } else if (failure.kind === 'rejected') {
        for (const entry of this.sending?.answers ?? []) if (!this.waiting.has(entry.questionId)) this.waiting.set(entry.questionId, entry);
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
