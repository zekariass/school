import type { ExamClientSignal, ExamSignalEntry } from './types';

/**
 * The signals an exam screen may report: the app lost or regained the front, the phone went offline or came back. They are
 * **reported, never judged**: nothing here changes what the student sees or can do, and the API shows them to the teacher as a
 * timeline. They live in memory until sent (never on disk) and a failure to send is never shown to the student.
 */

/** The API takes at most 50 per request (and 500 per attempt). */
export const SIGNAL_BATCH = 50;
export const SIGNAL_QUEUE_CAP = 200;
export const SIGNAL_DELAY_MS = 1500;
export const SIGNAL_RETRY_MS = 10_000;

/** The signal for a change of the app's state: leaving the front is FOCUS_LOST, returning is FOCUS_RETURNED, anything else none. */
export function focusSignal(previous: string | null | undefined, next: string): ExamClientSignal | null {
  if (previous === 'active' && next !== 'active') return 'FOCUS_LOST';
  if (previous !== 'active' && next === 'active') return 'FOCUS_RETURNED';
  return null;
}

/** The signal for a change of the connection. */
export const connectionSignal = (online: boolean): ExamClientSignal => (online ? 'RECONNECTED' : 'OFFLINE');

export type SendFailure = 'retry' | 'drop';

export interface SignalDeps {
  send: (signals: ExamSignalEntry[]) => Promise<void>;
  /** 'drop' for an answer that no retry can improve (the attempt is over, another device); 'retry' for no connection and faults. */
  classify: (error: unknown) => SendFailure;
  /** The device's clock as an ISO instant: sent "for context only" (the API keeps it only when it is near its own). */
  now: () => string;
}

export class SignalOutbox {
  private queue: ExamSignalEntry[] = [];
  private last: ExamClientSignal | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private running: Promise<void> | null = null;
  private stopped = false;

  constructor(private readonly deps: SignalDeps) {}

  /** Notes a signal; the same signal twice in a row is one (a flicker of the same state). */
  note(type: ExamClientSignal): void {
    if (this.stopped || this.last === type) return;
    this.last = type;
    this.queue.push({ type, clientTime: this.deps.now() });
    if (this.queue.length > SIGNAL_QUEUE_CAP) this.queue.splice(0, this.queue.length - SIGNAL_QUEUE_CAP);
    this.schedule(SIGNAL_DELAY_MS);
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

  /** Nothing more is kept or sent (the attempt is no longer this screen's). */
  discard(): void {
    this.stopped = true;
    this.clear();
    this.queue = [];
  }

  /** The screen is gone: one last attempt, then nothing more is kept or sent. */
  async stop(): Promise<void> {
    await this.flush();
    this.stopped = true;
    this.clear();
    this.queue = [];
  }

  private async drain(): Promise<void> {
    while (this.queue.length > 0 && !this.stopped) {
      const batch = this.queue.slice(0, SIGNAL_BATCH);
      try {
        await this.deps.send(batch);
        this.queue.splice(0, batch.length);
      } catch (error) {
        if (this.deps.classify(error) === 'drop') {
          this.queue = [];
        } else {
          this.schedule(SIGNAL_RETRY_MS);
        }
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
    this.timer = setTimeout(() => void this.flush(), ms);
  }
}
