import { ApiRequestError } from '@/lib/api-error';

import { IN_PROGRESS_CODE } from './pay-key';
import type { ChildBalance, CreditEntry, Installment, Invoice, InvoiceStatus, InvoiceSummary, Receipt } from './types';

/**
 * What a fees screen shows, decided from the payload alone. The API decides who may see and pay what; the app only words it.
 * Nothing here adds, subtracts or splits an amount: balances, totals, what an instalment still asks and what a receipt applied
 * are the API's numbers.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Ids are the only thing a route carries; a param that is not one is "nothing here" and no request is made. */
export const isUuid = (value: unknown): value is string => typeof value === 'string' && UUID.test(value);

// --- failures --------------------------------------------------------------------------------------------------------------

/** No answer at all (offline, timeout): nothing is kept on the phone, so the screen says it needs a connection. */
export function needsConnection(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === undefined && error.problem === undefined;
}

/** The school has not turned fees on (403 `fee.feature_disabled`). The family endpoints answer an empty list instead. */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'fee.feature_disabled';
}

/** The record is gone or never was theirs: the API answers the same 404 for both (`fee.invoice_not_found`, `fee.receipt_not_found`). */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && (error.status === 404 || error.status === 403);
}

/** A payment that is not this person's (or unknown): the same 404 `payment.not_found`. */
export function isPaymentGone(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 404 && error.problem?.code === 'payment.not_found';
}

/** Paying is not switched on for this school or the payment was refused as "not payable" (404 `payment.payable_not_found`). */
export function isPayNotAvailable(error: unknown): boolean {
  return error instanceof ApiRequestError && error.problem?.code === 'payment.payable_not_found';
}

export type ListState = 'loading' | 'offline' | 'off' | 'error' | 'empty' | 'ready';

/** One state for a list screen (nothing is persisted: a phone opened offline has nothing to show). */
export function listState(query: { isPending: boolean; isError: boolean; error: unknown; fetchStatus: 'fetching' | 'paused' | 'idle'; hasItems: boolean }): ListState {
  if (query.hasItems) return 'ready';
  if (query.isPending) return query.fetchStatus === 'paused' ? 'offline' : 'loading';
  if (query.isError) return isFeatureOff(query.error) ? 'off' : needsConnection(query.error) ? 'offline' : 'error';
  return 'empty';
}

// --- invoices ----------------------------------------------------------------------------------------------------------------

/** The statuses in which an invoice still asks for money (the API refuses a payment on any other). */
const OPEN_INVOICE: ReadonlySet<InvoiceStatus> = new Set<InvoiceStatus>(['ISSUED', 'PARTIALLY_PAID', 'OVERDUE']);

export const invoiceTakesPayment = (status: InvoiceStatus): boolean => OPEN_INVOICE.has(status);

/**
 * "Pay online" is offered only when the API says this guardian can pay (`canPay`), the invoice still asks for money and a
 * balance is left. Whether paying really works is the API's answer to the start (the school may not have a provider).
 */
export function canOfferPay(invoice: Pick<Invoice, 'canPay' | 'status' | 'balanceMinor'>): boolean {
  return invoice.canPay && invoiceTakesPayment(invoice.status) && invoice.balanceMinor > 0;
}

/**
 * The instalments that can be paid one at a time: only where there is a choice to make (several instalments), and only those not
 * paid in full. The API decides what is due on each.
 */
export function payableInstallments(invoice: Pick<Invoice, 'installments'>): Installment[] {
  if (invoice.installments.length < 2) return [];
  return invoice.installments.filter((installment) => installment.paidMinor < installment.amountMinor);
}

export type InstallmentState = 'paid' | 'partly' | 'open';

/** The state of one instalment from the API's two numbers (a comparison, not a sum). */
export function installmentState(installment: Pick<Installment, 'amountMinor' | 'paidMinor'>): InstallmentState {
  if (installment.paidMinor >= installment.amountMinor) return 'paid';
  return installment.paidMinor > 0 ? 'partly' : 'open';
}

/** Whether the API says part of what a child owes is past its due date. */
export const balanceHasOverdue = (balance: Pick<ChildBalance, 'overdueMinor'>): boolean => balance.overdueMinor > 0;

/** The pages of a list as one list. */
export function flattenInvoices(pages: readonly { items: InvoiceSummary[] }[] | undefined): InvoiceSummary[] {
  return (pages ?? []).flatMap((page) => page.items);
}

export function flattenReceipts(pages: readonly { items: Receipt[] }[] | undefined): Receipt[] {
  return (pages ?? []).flatMap((page) => page.items);
}

/** The children whose fees this adult may see (the API decides again: a child it may not see yields nothing). */
export function childrenWithFeeAccess<T extends { permissions: { canViewFees: boolean } }>(children: readonly T[] | undefined): T[] {
  return (children ?? []).filter((child) => child.permissions.canViewFees);
}

/** The line of a receipt: an amount on an invoice, on one instalment of it, or the credit kept. Only which words to use. */
export type ReceiptLineKind = 'credit' | 'invoice' | 'installment';

export function receiptLineKind(line: { type: 'INVOICE' | 'CREDIT'; installmentNo?: number | undefined }): ReceiptLineKind {
  if (line.type === 'CREDIT') return 'credit';
  return line.installmentNo ? 'installment' : 'invoice';
}

/** Whether the receipt was voided (the API says so; the reason is never sent to a guardian). */
export const isVoided = (receipt: Pick<Receipt, 'status'>): boolean => receipt.status === 'VOIDED';

/** The movement a reversal takes back, when it is among those the API sent. Only which words to use. */
export function reversedEntry(entry: Pick<CreditEntry, 'reversesId'>, entries: readonly CreditEntry[]): CreditEntry | undefined {
  return entry.reversesId ? entries.find((other) => other.id === entry.reversesId) : undefined;
}

// --- starting a payment -------------------------------------------------------------------------------------------------------

export type StartFailure =
  /** The server is still carrying out the same request (409 `idempotency.in_progress`): press again in a moment. */
  | { kind: 'starting' }
  /** The call never got an answer: whether the payment started is not known (a retry with the same key is safe). */
  | { kind: 'unknown' }
  /** Paying is not switched on for this school, or this payable cannot be paid (404 `payment.payable_not_found`). */
  | { kind: 'notAvailable'; detail: string | undefined }
  /** Too many starts (429): wait the seconds the server said. */
  | { kind: 'wait'; seconds: number }
  /** The API's own sentence (already in the person's language). */
  | { kind: 'problem'; detail: string }
  | { kind: 'generic' };

/** What to tell the payer when "start paying" failed. Only the API's words and the app's generic sentences, never a guess. */
export function startFailure(error: unknown): StartFailure {
  if (!(error instanceof ApiRequestError)) return { kind: 'generic' };
  if (needsConnection(error)) return { kind: 'unknown' };
  if (error.problem?.code === IN_PROGRESS_CODE) return { kind: 'starting' };
  if (isPayNotAvailable(error)) return { kind: 'notAvailable', detail: error.problem?.detail };
  if (error.status === 429 && error.retryAfterSeconds) return { kind: 'wait', seconds: error.retryAfterSeconds };
  const detail = error.problem?.detail;
  return detail ? { kind: 'problem', detail } : { kind: 'generic' };
}
