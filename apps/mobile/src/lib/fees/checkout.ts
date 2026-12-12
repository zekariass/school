import type { Payment } from './types';

/** What the phone can pay through the payment core: an invoice, one instalment of it (fees), a held tutoring lesson (M46) or a held group-class place (M47). */
export type FeePayableType = 'SCHOOL_INVOICE' | 'SCHOOL_INVOICE_INSTALLMENT' | 'TUTORING_BOOKING' | 'GROUP_ENROLMENT';

export interface Payable {
  payableType: FeePayableType;
  payableId: string;
}

/**
 * The only address the phone ever opens for a payment: the `https` checkout link the API returned for this payment. Anything
 * else (another scheme, credentials in the address, a relative path, no link) is no address at all.
 */
export function safeCheckoutUrl(value: string | null | undefined): string | null {
  if (!value) return null;
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }
  if (url.protocol !== 'https:' || url.username !== '' || url.password !== '' || url.hostname === '') return null;
  return url.href;
}

export type Outcome = 'succeeded' | 'pending' | 'review' | 'failed' | 'cancelled' | 'reversed';

/**
 * What a payment is, from what the API stored and nothing else. `succeeded` only for SUCCEEDED that needs no review; a status
 * this app does not know is `pending`, never success.
 */
export function outcomeOf(payment: Pick<Payment, 'status' | 'needsReview'>): Outcome {
  if (payment.status === 'REVERSED') return 'reversed';
  if (payment.needsReview) return 'review';
  if (payment.status === 'SUCCEEDED') return 'succeeded';
  if (payment.status === 'FAILED') return 'failed';
  if (payment.status === 'CANCELLED') return 'cancelled';
  return 'pending';
}

/** Whether nothing more is expected of this payment by itself: not open, and not waiting for a person to check it. */
export const isSettled = (outcome: Outcome): boolean => outcome !== 'pending' && outcome !== 'review';

export type AfterStart =
  | { kind: 'open'; url: string }
  /** An open attempt whose link cannot be used (not https). */
  | { kind: 'unsafe' }
  /** Nothing to open: show what the payment is and let the payer check it. */
  | { kind: 'check'; outcome: Outcome };

/** What to do with the answer of "start paying". */
export function afterStart(payment: Pick<Payment, 'status' | 'needsReview' | 'checkoutUrl'>): AfterStart {
  const outcome = outcomeOf(payment);
  if (outcome !== 'pending' || !payment.checkoutUrl) return { kind: 'check', outcome };
  const url = safeCheckoutUrl(payment.checkoutUrl);
  return url ? { kind: 'open', url } : { kind: 'unsafe' };
}

/** The stored payment of an answer, without the link. */
export function withoutLink({ checkoutUrl, ...rest }: Payment): Omit<Payment, 'checkoutUrl'> {
  void checkoutUrl;
  return rest;
}

/** How often, and how many times, a still unconfirmed payment is read again before the screen leaves it to the person. */
export const POLL_MS = 5_000;
export const MAX_POLLS = 24;

/** The least time between two asks of the provider through the server (the endpoint is rate limited per payer). */
export const CONFIRM_MIN_GAP_MS = 10_000;

/**
 * Whether coming back to the app should ask the server to confirm again: only while the payment is not settled (or not read
 * yet) and not sooner than the minimum gap after the last ask. The Android custom tab gives no "closed" signal, so returning to
 * the app is the moment the payer is back from the provider's page.
 */
export function shouldConfirmOnForeground(outcome: Outcome | null, lastAskedAt: number | null, now: number): boolean {
  if (outcome !== null && outcome !== 'pending') return false;
  return lastAskedAt === null || now - lastAskedAt >= CONFIRM_MIN_GAP_MS;
}

/**
 * Whether the stored payment is still worth reading again (a settled one never changes by itself). Failed reads count against the
 * bound like successful ones, so a server or connection that keeps failing is not asked for ever.
 */
export function keepPolling(payment: Pick<Payment, 'status' | 'needsReview'> | undefined, reads: number, failures = 0): boolean {
  return !!payment && outcomeOf(payment) === 'pending' && reads + failures < MAX_POLLS;
}
