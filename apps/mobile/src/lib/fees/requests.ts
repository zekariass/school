import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { withoutLink, type Payable } from './checkout';
import { FEES_PAGE_SIZE } from './keys';
import type { ChildBalance, Credit, Invoice, InvoicePage, Payment, PaymentStatusView, Receipt, ReceiptPage } from './types';

/**
 * One call per endpoint of the family fees and the payment core, typed from the generated client. Only the start of a payment
 * carries an `Idempotency-Key` (the one endpoint that supports it); confirm and reads carry none.
 */

const page = (cursor: string | undefined, limit: number = FEES_PAGE_SIZE) => ({ limit, ...(cursor ? { cursor } : {}) });

// --- reading ---------------------------------------------------------------------------------------------------------------

/** What each child owes, per school: the open invoices only (the API sends no row for a child with nothing open). */
export const fetchBalances = (): Promise<ChildBalance[]> => request(async () => unwrap(await api.GET('/api/v1/me/fees/balances')));

export const fetchInvoices = (studentId: string | null, cursor?: string, limit?: number): Promise<InvoicePage> =>
  request(async () => unwrap(await api.GET('/api/v1/me/fees/invoices', { params: { query: { ...page(cursor, limit), ...(studentId ? { studentId } : {}) } } })));

export const fetchInvoice = (invoiceId: string): Promise<Invoice> =>
  request(async () => unwrap(await api.GET('/api/v1/me/fees/invoices/{invoiceId}', { params: { path: { invoiceId } } })));

export const fetchReceipts = (studentId: string | null, cursor?: string, limit?: number): Promise<ReceiptPage> =>
  request(async () => unwrap(await api.GET('/api/v1/me/fees/receipts', { params: { query: { ...page(cursor, limit), ...(studentId ? { studentId } : {}) } } })));

export const fetchReceipt = (receiptId: string): Promise<Receipt> =>
  request(async () => unwrap(await api.GET('/api/v1/me/fees/receipts/{receiptId}', { params: { path: { receiptId } } })));

/** The PDF of one receipt, made by the API on demand. Only for the share flow: the bytes are never cached. */
export const fetchReceiptPdf = (receiptId: string): Promise<ArrayBuffer> =>
  request(
    async () =>
      unwrap(await api.GET('/api/v1/me/fees/receipts/{receiptId}/pdf', { params: { path: { receiptId } }, parseAs: 'arrayBuffer' })) as unknown as ArrayBuffer,
  );

/** The credit held for the caller's children, per school and currency, with its latest movements (at most 100 each). */
export const fetchCredits = (studentId: string | null): Promise<Credit[]> =>
  request(async () => unwrap(await api.GET('/api/v1/me/fees/credits', { params: { query: studentId ? { studentId } : {} } })));

// --- paying ----------------------------------------------------------------------------------------------------------------

/** The header the server sets when it answers with the stored response of an earlier request that carried the same key. */
export const REPLAYED_HEADER = 'Idempotent-Replayed';

/**
 * Starts (or resumes) paying one payable. The amount comes from the invoice, never from here. The answer carries the checkout
 * link while the payment is open: the caller opens it once and drops it. `replayed`: the answer is a copy of an earlier one.
 */
export const startPayment = (payable: Payable, idempotencyKey: string): Promise<{ payment: Payment; replayed: boolean }> =>
  request(async () => {
    const result = await api.POST('/api/v1/payments', {
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { payableType: payable.payableType, payableId: payable.payableId },
    });
    return { payment: unwrap(result), replayed: result.response.headers.get(REPLAYED_HEADER) === 'true' };
  });

/** The payment with its link while it is open: only for the pay flow, after a replayed answer. Never cached. */
export const readPaymentForCheckout = (paymentId: string): Promise<Payment> =>
  request(async () => unwrap(await api.GET('/api/v1/payments/{paymentId}', { params: { path: { paymentId } } })));

/** The enabled countries, for the number of decimals of each currency (public facts, nothing about the caller). */
export const fetchCountries = () => request(async () => unwrap(await api.GET('/api/v1/reference/countries')));

/** The server asks the provider now and records the outcome (rate limited per payer). The answer's link is dropped. */
export const confirmPayment = (paymentId: string): Promise<PaymentStatusView> =>
  request(async () => withoutLink(unwrap(await api.POST('/api/v1/payments/{paymentId}/confirm', { params: { path: { paymentId } } }))));

/** The payment as the server stores it (no provider call). The answer's link is dropped. */
export const fetchPayment = (paymentId: string): Promise<PaymentStatusView> =>
  request(async () => withoutLink(unwrap(await api.GET('/api/v1/payments/{paymentId}', { params: { path: { paymentId } } }))));
