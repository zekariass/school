/**
 * The payment this app started and has not yet seen settled: two ids (the payment and its invoice), in memory only. It exists
 * for two things: the invoice page can say "you started a payment, check its status", and a way back from the provider's page
 * (a link that opens the app) can land on that payment's status. It never holds an amount, a name, a reference or a link; a
 * payment the person has not started on this phone is simply not known (the invoices and receipts show what the server
 * recorded). It is dropped at sign-out and when the session ends (`clearFeesMemory`).
 */

import { isUuid } from './model';

export interface PendingPayment {
  paymentId: string;
  invoiceId: string;
}

let current: PendingPayment | null = null;
const listeners = new Set<() => void>();

function emit() {
  for (const listener of [...listeners]) listener();
}

/** Remembers the payment just started. Anything that is not two ids is refused. */
export function rememberPendingPayment(next: PendingPayment): void {
  if (!isUuid(next.paymentId) || !isUuid(next.invoiceId)) return;
  current = { paymentId: next.paymentId, invoiceId: next.invoiceId };
  emit();
}

export function getPendingPayment(): PendingPayment | null {
  return current;
}

/** Forgets the payment (it settled, or the server does not know it). `paymentId` guards against forgetting a newer one. */
export function forgetPendingPayment(paymentId?: string): void {
  if (paymentId && current?.paymentId !== paymentId) return;
  if (!current) return;
  current = null;
  emit();
}

export function subscribePendingPayment(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** The pending payment of this invoice, if it is the one the app started. */
export function pendingFor(invoiceId: string, pending: PendingPayment | null): PendingPayment | null {
  return pending && pending.invoiceId === invoiceId ? pending : null;
}
