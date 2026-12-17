/**
 * When the app last asked the server to confirm each payment. Kept for the whole app (not per screen), so that two status
 * screens, or a screen opened again, do not ask the provider twice within the minimum gap. In memory, dropped at sign-out.
 */

const asked = new Map<string, number>();

export function noteAsked(paymentId: string, now: number): void {
  asked.set(paymentId, now);
}

export function lastAskedAt(paymentId: string): number | null {
  return asked.get(paymentId) ?? null;
}

export function clearAsked(): void {
  asked.clear();
}
