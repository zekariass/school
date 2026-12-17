import { afterEach, describe, expect, it, vi } from 'vitest';

import { clearAsked, lastAskedAt, noteAsked } from './asked';
import { clearPendingPayments, forgetPendingPayment, getLastPayment, getPendingPayment, pendingFor, rememberPendingPayment, subscribePendingPayment } from './pending';

const PAYMENT = '5b6e7f2a-0000-4000-8000-000000000001';
const OTHER_PAYMENT = '5b6e7f2a-0000-4000-8000-000000000003';
const INVOICE = '5b6e7f2a-0000-4000-8000-000000000002';

afterEach(() => {
  clearPendingPayments();
  clearAsked();
});

describe('the payment this phone started', () => {
  it('holds two ids and nothing else', () => {
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: INVOICE, amountMinor: 5000, checkoutUrl: 'https://pay.example/x' } as never);
    expect(getPendingPayment()).toEqual({ paymentId: PAYMENT, invoiceId: INVOICE });
    expect(getLastPayment()).toEqual({ paymentId: PAYMENT, invoiceId: INVOICE });
  });

  it('refuses anything that is not two ids', () => {
    rememberPendingPayment({ paymentId: 'abc', invoiceId: INVOICE });
    expect(getPendingPayment()).toBeNull();
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: 'https://evil.example' });
    expect(getPendingPayment()).toBeNull();
  });

  it('is forgotten as pending when it settled, but the way back still knows it', () => {
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: INVOICE });
    forgetPendingPayment(OTHER_PAYMENT);
    expect(getPendingPayment()?.paymentId).toBe(PAYMENT);
    forgetPendingPayment(PAYMENT);
    expect(getPendingPayment()).toBeNull();
    expect(getLastPayment()?.paymentId).toBe(PAYMENT);
  });

  it('is gone entirely at sign-out', () => {
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: INVOICE });
    clearPendingPayments();
    expect(getPendingPayment()).toBeNull();
    expect(getLastPayment()).toBeNull();
  });

  it('tells its subscribers and stops when they unsubscribe', () => {
    const listener = vi.fn();
    const stop = subscribePendingPayment(listener);
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: INVOICE });
    forgetPendingPayment(PAYMENT);
    expect(listener).toHaveBeenCalledTimes(2);
    stop();
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: INVOICE });
    expect(listener).toHaveBeenCalledTimes(2);
  });

  it('belongs to one invoice only', () => {
    rememberPendingPayment({ paymentId: PAYMENT, invoiceId: INVOICE });
    expect(pendingFor(INVOICE, getPendingPayment())).toEqual({ paymentId: PAYMENT, invoiceId: INVOICE });
    expect(pendingFor('5b6e7f2a-0000-4000-8000-0000000000ff', getPendingPayment())).toBeNull();
    expect(pendingFor(INVOICE, null)).toBeNull();
  });
});

describe('when each payment was last asked about', () => {
  it('is kept per payment for the whole app and dropped at sign-out', () => {
    expect(lastAskedAt(PAYMENT)).toBeNull();
    noteAsked(PAYMENT, 1000);
    noteAsked(OTHER_PAYMENT, 2000);
    expect(lastAskedAt(PAYMENT)).toBe(1000);
    expect(lastAskedAt(OTHER_PAYMENT)).toBe(2000);
    clearAsked();
    expect(lastAskedAt(PAYMENT)).toBeNull();
  });
});
