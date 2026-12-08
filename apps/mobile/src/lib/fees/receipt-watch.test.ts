import { afterEach, describe, expect, it, vi } from 'vitest';

import { awaitingReceipt, clearAwaiting, clearReceiptWatch, invoiceMoved, markPaid, noteStarted, receiptAppeared, subscribeReceiptWatch } from './receipt-watch';

const marker = { invoiceId: 'i-1', status: 'ISSUED', balanceMinor: 5000, since: '2030-01-01T10:00:00Z' } as const;
const receipt = (issuedAt: string, invoiceId: string | undefined) => ({ issuedAt, lines: [{ type: 'INVOICE' as const, amountMinor: 1, invoiceId }] });

afterEach(() => clearReceiptWatch());

describe('paid, receipt on its way', () => {
  it('marks the invoice only once its payment was seen to succeed', () => {
    noteStarted('p-1', marker);
    expect(awaitingReceipt('i-1')).toBeNull();
    markPaid('p-1');
    expect(awaitingReceipt('i-1')).toEqual(marker);
  });

  it('keeps the first look at the invoice when a payment is resumed', () => {
    noteStarted('p-1', marker);
    noteStarted('p-1', { ...marker, balanceMinor: 1 });
    markPaid('p-1');
    expect(awaitingReceipt('i-1')?.balanceMinor).toBe(5000);
  });

  it('does nothing for a payment this phone did not start, and marks once', () => {
    markPaid('p-9');
    expect(awaitingReceipt('i-1')).toBeNull();
    noteStarted('p-1', marker);
    markPaid('p-1');
    clearAwaiting('i-1');
    markPaid('p-1');
    expect(awaitingReceipt('i-1')).toBeNull();
  });

  it('is cleared at sign-out and tells its subscribers', () => {
    const listener = vi.fn();
    const stop = subscribeReceiptWatch(listener);
    noteStarted('p-1', marker);
    markPaid('p-1');
    clearReceiptWatch();
    expect(awaitingReceipt('i-1')).toBeNull();
    expect(listener).toHaveBeenCalledTimes(2);
    stop();
  });

  it('knows that the invoice moved by its status or its balance', () => {
    expect(invoiceMoved(marker, { status: 'ISSUED', balanceMinor: 5000 })).toBe(false);
    expect(invoiceMoved(marker, { status: 'PARTIALLY_PAID', balanceMinor: 5000 })).toBe(true);
    expect(invoiceMoved(marker, { status: 'ISSUED', balanceMinor: 2000 })).toBe(true);
  });

  it('knows its receipt: for this invoice, issued since the payment was started', () => {
    expect(receiptAppeared(marker, [receipt('2030-01-01T10:00:05Z', 'i-1')])).toBe(true);
    expect(receiptAppeared(marker, [receipt('2029-12-31T10:00:00Z', 'i-1')])).toBe(false);
    expect(receiptAppeared(marker, [receipt('2030-01-01T10:00:05Z', 'i-2')])).toBe(false);
    expect(receiptAppeared(marker, [receipt('2030-01-01T10:00:05Z', undefined)])).toBe(false);
    expect(receiptAppeared(marker, [])).toBe(false);
    expect(receiptAppeared(marker, undefined)).toBe(false);
    expect(receiptAppeared({ ...marker, since: 'nonsense' }, [receipt('2030-01-01T10:00:05Z', 'i-1')])).toBe(false);
  });
});
