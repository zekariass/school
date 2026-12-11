/**
 * The payment this app started: two ids (the payment and its invoice), in memory only. `pending` is the one not yet seen settled
 * (the invoice page says "you started a payment, check its status"); `last` is the one started most recently, settled or not,
 * for the way back from the provider's page, which must land on that payment even when its status screen already settled it.
 * Neither ever holds an amount, a name, a reference or a link; a payment the person has not started on this phone is simply not
 * known (the invoices and receipts show what the server recorded). Both are dropped at sign-out and when the session ends.
 */

import { isUuid } from './model';

export interface PendingPayment {
  paymentId: string;
  invoiceId: string;
}

let pending: PendingPayment | null = null;
let last: PendingPayment | null = null;
let lastAt = 0;
const listeners = new Set<() => void>();

function emit() {
  for (const listener of [...listeners]) listener();
}

/** Remembers the payment just started. Anything that is not two ids is refused. */
export function rememberPendingPayment(next: PendingPayment): void {
  if (!isUuid(next.paymentId) || !isUuid(next.invoiceId)) return;
  pending = { paymentId: next.paymentId, invoiceId: next.invoiceId };
  last = pending;
  lastAt = Date.now();
  emit();
}

export function getPendingPayment(): PendingPayment | null {
  return pending;
}

/** The payment a way back from the provider's page is about. */
export function getLastPayment(): PendingPayment | null {
  return last;
}

/** When that payment was started (for choosing between it and the newest lesson payment, `lib/lessons/pending.ts`). */
export function getLastPaymentAt(): number {
  return lastAt;
}

/** The payment settled, or the server does not know it. `paymentId` guards against forgetting a newer one. */
export function forgetPendingPayment(paymentId: string): void {
  if (pending?.paymentId !== paymentId) return;
  pending = null;
  emit();
}

/** Sign-out and end of the session. */
export function clearPendingPayments(): void {
  pending = null;
  last = null;
  lastAt = 0;
  emit();
}

export function subscribePendingPayment(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** The pending payment of this invoice, if it is the one the app started. */
export function pendingFor(invoiceId: string, payment: PendingPayment | null): PendingPayment | null {
  return payment && payment.invoiceId === invoiceId ? payment : null;
}
