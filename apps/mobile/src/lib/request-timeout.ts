/**
 * How long a request may take before the phone gives up. Most calls: 15 seconds, so an unreachable host fails instead of hanging
 * the screen. Starting a payment makes the server call the payment provider and wait for it, so it gets longer: giving up early
 * leaves the person not knowing whether it started.
 */
export const REQUEST_TIMEOUT_MS = 15_000;
export const PAYMENT_START_TIMEOUT_MS = 45_000;

export function requestTimeoutMs(method: string | undefined, url: string): number {
  const path = url.split(/[?#]/)[0] ?? '';
  return method?.toUpperCase() === 'POST' && /\/api\/v1\/payments\/?$/.test(path) ? PAYMENT_START_TIMEOUT_MS : REQUEST_TIMEOUT_MS;
}
