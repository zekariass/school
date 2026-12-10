/** A random UUID v4, also where `crypto.randomUUID` is missing (plain-http origins). */
export function newIdempotencyKey(): string {
  const c = globalThis.crypto;
  if (typeof c?.randomUUID === "function") return c.randomUUID();
  const bytes = new Uint8Array(16);
  c.getRandomValues(bytes);
  bytes[6] = (bytes[6]! & 0x0f) | 0x40;
  bytes[8] = (bytes[8]! & 0x3f) | 0x80;
  const hex = [...bytes].map((b) => b.toString(16).padStart(2, "0"));
  return `${hex.slice(0, 4).join("")}-${hex.slice(4, 6).join("")}-${hex.slice(6, 8).join("")}-${hex.slice(8, 10).join("")}-${hex.slice(10).join("")}`;
}

/**
 * One `Idempotency-Key` per user action: a retry of the same request (the connection dropped, the answer was lost) reuses its key
 * so the server cannot apply it twice; any change to the request is a new action with a new key. `fingerprint` is the request's
 * content as text.
 */
export interface Attempt {
  key: string;
  fingerprint: string;
}

export function attemptFor(previous: Attempt | null, fingerprint: string, newKey: () => string = newIdempotencyKey): Attempt {
  return previous && previous.fingerprint === fingerprint ? previous : { key: newKey(), fingerprint };
}

/** Whether to keep the attempt after a failure: only when the server may have received it (no answer at all, or a 5xx). */
export function keepAttemptAfter(status: number | undefined): boolean {
  return status === undefined || status >= 500;
}

/** The attempt a form is on, as the hook keeps it: `begin` for each send, then `succeeded` or `failed` with the API's status. */
export function createAttemptTracker(newKey: () => string = newIdempotencyKey) {
  let current: Attempt | null = null;
  return {
    begin(fingerprint: string): string {
      current = attemptFor(current, fingerprint, newKey);
      return current.key;
    },
    succeeded(): void {
      current = null;
    },
    failed(status: number | undefined): void {
      if (!keepAttemptAfter(status)) current = null;
    },
  };
}
