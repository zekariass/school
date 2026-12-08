import { newIdempotencyKey } from "@/lib/console/idempotency";

/**
 * The `Idempotency-Key` of a create: the same while the same request is retried, a new one when what is sent changed or after
 * it succeeded. The fingerprint stays in memory. Pure but for the random key.
 */
export function createKeyTracker(make: () => string = newIdempotencyKey) {
  let held: { fingerprint: string; key: string } | null = null;
  return {
    keyFor(body: unknown): string {
      const fingerprint = JSON.stringify(body);
      if (held?.fingerprint !== fingerprint) held = { fingerprint, key: make() };
      return held.key;
    },
    done(): void {
      held = null;
    },
  };
}
