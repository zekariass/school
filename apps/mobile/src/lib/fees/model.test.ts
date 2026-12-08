import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  balanceHasOverdue,
  canOfferPay,
  childrenWithFeeAccess,
  flattenInvoices,
  flattenReceipts,
  installmentState,
  invoiceTakesPayment,
  isFeatureOff,
  isNothingHere,
  isPayNotAvailable,
  isPaymentGone,
  isUuid,
  isVoided,
  listState,
  needsConnection,
  payableInstallments,
  receiptLineKind,
  startFailure,
} from './model';
import type { InvoiceStatus } from './types';

const problem = (status: number, code: string, detail = 'detail', retry?: number) =>
  new ApiRequestError(status, { type: 'about:blank', title: 't', status, detail, code } as never, retry === undefined ? undefined : { retryAfterSeconds: retry });
const offline = () => new ApiRequestError(undefined);

describe('failures', () => {
  it('knows a call that got no answer', () => {
    expect(needsConnection(offline())).toBe(true);
    expect(needsConnection(problem(500, 'x'))).toBe(false);
    expect(needsConnection(new Error('x'))).toBe(false);
  });
  it('knows the feature off, nothing here, a payment that is not theirs, and pay not available', () => {
    expect(isFeatureOff(problem(403, 'fee.feature_disabled'))).toBe(true);
    expect(isFeatureOff(problem(403, 'other'))).toBe(false);
    expect(isNothingHere(problem(404, 'fee.invoice_not_found'))).toBe(true);
    expect(isNothingHere(problem(403, 'x'))).toBe(true);
    expect(isNothingHere(problem(500, 'x'))).toBe(false);
    expect(isPaymentGone(problem(404, 'payment.not_found'))).toBe(true);
    expect(isPaymentGone(problem(404, 'payment.payable_not_found'))).toBe(false);
    expect(isPayNotAvailable(problem(404, 'payment.payable_not_found'))).toBe(true);
  });
});

describe('listState', () => {
  const base = { isPending: false, isError: false, error: null, fetchStatus: 'idle' as const, hasItems: false };
  it('walks through the states', () => {
    expect(listState({ ...base, isPending: true, fetchStatus: 'fetching' })).toBe('loading');
    expect(listState({ ...base, isPending: true, fetchStatus: 'paused' })).toBe('offline');
    expect(listState({ ...base, isError: true, error: problem(403, 'fee.feature_disabled') })).toBe('off');
    expect(listState({ ...base, isError: true, error: offline() })).toBe('offline');
    expect(listState({ ...base, isError: true, error: problem(500, 'x') })).toBe('error');
    expect(listState({ ...base })).toBe('empty');
    expect(listState({ ...base, hasItems: true, isError: true, error: offline() })).toBe('ready');
  });
});

describe('what an invoice offers', () => {
  const statuses: InvoiceStatus[] = ['DRAFT', 'ISSUED', 'PARTIALLY_PAID', 'PAID', 'OVERDUE', 'VOID', 'CANCELLED'];
  it('takes payment only while it asks for money', () => {
    expect(statuses.filter(invoiceTakesPayment)).toEqual(['ISSUED', 'PARTIALLY_PAID', 'OVERDUE']);
  });
  it('offers "Pay" only with canPay, an open invoice and a balance', () => {
    expect(canOfferPay({ canPay: true, status: 'ISSUED', balanceMinor: 100 })).toBe(true);
    expect(canOfferPay({ canPay: true, status: 'OVERDUE', balanceMinor: 100 })).toBe(true);
    expect(canOfferPay({ canPay: false, status: 'ISSUED', balanceMinor: 100 })).toBe(false);
    expect(canOfferPay({ canPay: true, status: 'PAID', balanceMinor: 0 })).toBe(false);
    expect(canOfferPay({ canPay: true, status: 'ISSUED', balanceMinor: 0 })).toBe(false);
    for (const status of ['DRAFT', 'VOID', 'CANCELLED', 'PAID'] as const) expect(canOfferPay({ canPay: true, status, balanceMinor: 100 })).toBe(false);
  });
  it('lets an instalment be paid alone only where there is a choice, and only until it is paid in full', () => {
    const one = { id: 'a', number: 1, dueDate: '2030-01-01', amountMinor: 100, paidMinor: 0 };
    const two = { id: 'b', number: 2, dueDate: '2030-02-01', amountMinor: 100, paidMinor: 100 };
    const three = { id: 'c', number: 3, dueDate: '2030-03-01', amountMinor: 100, paidMinor: 40 };
    expect(payableInstallments({ installments: [one] })).toEqual([]);
    expect(payableInstallments({ installments: [] })).toEqual([]);
    expect(payableInstallments({ installments: [one, two, three] }).map((i) => i.id)).toEqual(['a', 'c']);
  });
  it('words an instalment from the API numbers by comparing them', () => {
    expect(installmentState({ amountMinor: 100, paidMinor: 100 })).toBe('paid');
    expect(installmentState({ amountMinor: 100, paidMinor: 150 })).toBe('paid');
    expect(installmentState({ amountMinor: 100, paidMinor: 1 })).toBe('partly');
    expect(installmentState({ amountMinor: 100, paidMinor: 0 })).toBe('open');
  });
  it('knows a balance with something past due', () => {
    expect(balanceHasOverdue({ overdueMinor: 1 })).toBe(true);
    expect(balanceHasOverdue({ overdueMinor: 0 })).toBe(false);
  });
});

describe('lists', () => {
  it('flattens pages in order', () => {
    expect(flattenInvoices([{ items: [{ id: '1' } as never] }, { items: [{ id: '2' } as never] }]).map((i) => i.id)).toEqual(['1', '2']);
    expect(flattenReceipts(undefined)).toEqual([]);
  });
  it('keeps the children whose fees the link allows seeing', () => {
    const kids = [
      { id: 'a', permissions: { canViewFees: true } },
      { id: 'b', permissions: { canViewFees: false } },
    ];
    expect(childrenWithFeeAccess(kids).map((k) => k.id)).toEqual(['a']);
    expect(childrenWithFeeAccess(undefined)).toEqual([]);
  });
});

describe('receipts', () => {
  it('words a line by its kind', () => {
    expect(receiptLineKind({ type: 'CREDIT' })).toBe('credit');
    expect(receiptLineKind({ type: 'INVOICE' })).toBe('invoice');
    expect(receiptLineKind({ type: 'INVOICE', installmentNo: 2 })).toBe('installment');
  });
  it('knows a voided receipt', () => {
    expect(isVoided({ status: 'VOIDED' })).toBe(true);
    expect(isVoided({ status: 'ISSUED' })).toBe(false);
  });
});

describe('ids in a route', () => {
  it('are uuids or nothing', () => {
    expect(isUuid('5b6e7f2a-0000-4000-8000-000000000001')).toBe(true);
    expect(isUuid('5B6E7F2A-0000-4000-8000-000000000001')).toBe(true);
    for (const value of ['', 'abc', '../x', 'unknown', undefined, null, 5, '5b6e7f2a-0000-4000-8000-000000000001/x']) expect(isUuid(value)).toBe(false);
  });
});

describe('startFailure: only the API words or the app generic ones', () => {
  it('says "we do not know" when nothing answered', () => {
    expect(startFailure(offline())).toEqual({ kind: 'unknown' });
  });
  it('says the payment is still starting while the server runs the same request', () => {
    expect(startFailure(problem(409, 'idempotency.in_progress', 'In progress'))).toEqual({ kind: 'starting' });
  });
  it('says paying is not available with the API sentence', () => {
    expect(startFailure(problem(404, 'payment.payable_not_found', 'Not payable'))).toEqual({ kind: 'notAvailable', detail: 'Not payable' });
  });
  it('says how long to wait on a rate limit', () => {
    expect(startFailure(problem(429, 'payment.rate_limited', 'Slow down', 30))).toEqual({ kind: 'wait', seconds: 30 });
  });
  it('shows the API sentence for other problems and a generic one otherwise', () => {
    expect(startFailure(problem(409, 'payment.in_progress', 'Another payment is open'))).toEqual({ kind: 'problem', detail: 'Another payment is open' });
    expect(startFailure(new ApiRequestError(503))).toEqual({ kind: 'generic' });
    expect(startFailure(new Error('x'))).toEqual({ kind: 'generic' });
  });
});
