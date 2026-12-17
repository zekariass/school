/**
 * "Paid, receipt on its way." The server records a payment's success before the fee ledger has settled the invoice and written
 * the receipt, so for a moment the invoice still shows the old balance and would offer paying it again. When this phone sees a
 * payment it started succeed, it marks that invoice and offers no "Pay" for it until the invoice's status or balance differs from
 * what it was when the payment was started, or a receipt for the invoice appears. In memory only, dropped at sign-out
 * (`clearFeesMemory`). The two figures kept are compared, never computed with.
 */

import type { Invoice, Receipt } from './types';

export interface InvoiceAtStart {
  invoiceId: string;
  status: Invoice['status'];
  balanceMinor: number;
  /** When the server says the payment was started: a receipt of it cannot be older. */
  since: string;
}

const started = new Map<string, InvoiceAtStart>();
const awaiting = new Map<string, InvoiceAtStart>();
const listeners = new Set<() => void>();

function emit() {
  for (const listener of [...listeners]) listener();
}

/** The invoice as it was when `paymentId` was started. A resumed payment keeps the first look. */
export function noteStarted(paymentId: string, invoice: InvoiceAtStart): void {
  if (!started.has(paymentId)) started.set(paymentId, { ...invoice });
}

/** The payment was seen to have succeeded: its invoice now waits for the ledger. */
export function markPaid(paymentId: string): void {
  const invoice = started.get(paymentId);
  if (!invoice) return;
  started.delete(paymentId);
  awaiting.set(invoice.invoiceId, invoice);
  emit();
}

export function awaitingReceipt(invoiceId: string): InvoiceAtStart | null {
  return awaiting.get(invoiceId) ?? null;
}

export function clearAwaiting(invoiceId: string): void {
  if (awaiting.delete(invoiceId)) emit();
}

export function clearReceiptWatch(): void {
  started.clear();
  awaiting.clear();
  emit();
}

export function subscribeReceiptWatch(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** Whether the invoice moved since the payment was started. */
export function invoiceMoved(marker: InvoiceAtStart, invoice: Pick<Invoice, 'status' | 'balanceMinor'>): boolean {
  return invoice.status !== marker.status || invoice.balanceMinor !== marker.balanceMinor;
}

/** Whether one of these receipts is for the marked invoice and was issued since the payment was started. */
export function receiptAppeared(marker: InvoiceAtStart, receipts: readonly Pick<Receipt, 'issuedAt' | 'lines'>[] | undefined): boolean {
  const since = Date.parse(marker.since);
  if (Number.isNaN(since)) return false;
  return (receipts ?? []).some((receipt) => Date.parse(receipt.issuedAt) >= since && receipt.lines.some((line) => line.invoiceId === marker.invoiceId));
}
