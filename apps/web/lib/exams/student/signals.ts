import type { ExamClientSignal, ExamSignalEntry } from "./types";

/**
 * The signals an exam page may report: it lost or regained the front, the browser went offline or came back. They are
 * **reported, never judged**: nothing here changes what the student sees or can do, and the API shows them to the teacher as a
 * timeline. They live in memory until sent and a failure to send is never shown to the student.
 */

/** The API takes at most 50 per request (and 500 per attempt). */
export const SIGNAL_BATCH = 50;
export const SIGNAL_QUEUE_CAP = 200;
export const SIGNAL_DELAY_MS = 1500;
export const SIGNAL_RETRY_MS = 10_000;

export type SendFailure = "retry" | "drop";

export interface SignalDeps {
  send: (signals: ExamSignalEntry[]) => Promise<void>;
  /** 'drop' for an answer that no retry can improve (the attempt is over, another device); 'retry' otherwise. */
  classify: (error: unknown) => SendFailure;
  /** The server's time as far as the page knows it, as an ISO instant. */
  now: () => string;
}

export class SignalOutbox {
  private queue: ExamSignalEntry[] = [];
  /** A running exam starts in front and connected: only changes from that are noted. */
  private focused = true;
  private connected = true;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private running: Promise<void> | null = null;
  private stopped = false;
  /** Raised by `start`, so that a `stop` still sending does not silence a screen that is shown again. */
  private epoch = 0;

  constructor(private readonly deps: SignalDeps) {}

  /** The page left or returned to the front. */
  focus(focused: boolean): void {
    if (this.stopped || this.focused === focused) return;
    this.focused = focused;
    this.note(focused ? "FOCUS_RETURNED" : "FOCUS_LOST");
  }

  /** The browser lost or regained its connection. */
  connection(connected: boolean): void {
    if (this.stopped || this.connected === connected) return;
    this.connected = connected;
    this.note(connected ? "RECONNECTED" : "OFFLINE");
  }

  pending(): number {
    return this.queue.length;
  }

  /** Sends what waits (a batch at a time), now. Failures stay quiet: a retry is scheduled or the batch dropped. */
  flush(): Promise<void> {
    this.clear();
    this.running ??= this.drain().finally(() => {
      this.running = null;
    });
    return this.running;
  }

  /** The screen is gone: one last attempt, then nothing more is kept or sent. */
  async stop(): Promise<void> {
    const epoch = this.epoch;
    await this.flush();
    if (epoch !== this.epoch) return;
    this.stopped = true;
    this.clear();
    this.queue = [];
  }

  /** Drops what waits and sends nothing more. */
  discard(): void {
    this.stopped = true;
    this.clear();
    this.queue = [];
  }

  /** The page is shown again after `stop` (React runs effects twice in development). */
  start(): void {
    this.epoch += 1;
    this.stopped = false;
    if (this.queue.length > 0 && this.timer === null) this.schedule(SIGNAL_DELAY_MS);
  }

  private note(type: ExamClientSignal): void {
    this.queue.push({ type, clientTime: this.deps.now() });
    if (this.queue.length > SIGNAL_QUEUE_CAP) this.queue.splice(0, this.queue.length - SIGNAL_QUEUE_CAP);
    this.schedule(SIGNAL_DELAY_MS);
  }

  private async drain(): Promise<void> {
    while (this.queue.length > 0 && !this.stopped) {
      const batch = this.queue.slice(0, SIGNAL_BATCH);
      try {
        await this.deps.send(batch);
        this.queue.splice(0, batch.length);
      } catch (error) {
        if (this.deps.classify(error) === "drop") this.queue = [];
        else this.schedule(SIGNAL_RETRY_MS);
        return;
      }
    }
  }

  private clear(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }

  private schedule(ms: number): void {
    if (this.stopped) return;
    this.clear();
    this.timer = setTimeout(() => {
      this.timer = null;
      void this.flush();
    }, ms);
  }
}
