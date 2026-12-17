import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { clearPayKeys } from './pay-key';
import { runPayment, type PayDeps } from './pay-flow';
import { clearPendingPayments, getLastPayment, getPendingPayment } from './pending';
import { awaitingReceipt, clearReceiptWatch, markPaid } from './receipt-watch';
import { endFeesEpoch } from './session-epoch';
import type { Payment } from './types';

const PAYMENT = '5b6e7f2a-0000-4000-8000-000000000001';
const INVOICE = '5b6e7f2a-0000-4000-8000-000000000002';
const payable = { payableType: 'SCHOOL_INVOICE', payableId: INVOICE } as const;
const invoice = { invoiceId: INVOICE, status: 'ISSUED', balanceMinor: 5000 } as const;

const payment = (over: Partial<Payment> = {}): Payment => ({
  id: PAYMENT,
  currencyCode: 'USD',
  expiresAt: '2030-01-01T00:00:00Z',
  initiatedAt: '2030-01-01T00:00:00Z',
  payableId: INVOICE,
  payableType: 'SCHOOL_INVOICE',
  providerCode: 'X',
  status: 'PENDING',
  checkoutUrl: 'https://pay.example/c/1',
  ...over,
});

const problem = (status: number, code: string) => new ApiRequestError(status, { type: 'about:blank', title: 't', status, detail: 'd', code } as never);

function deps(over: Partial<PayDeps> = {}): PayDeps {
  let n = 0;
  return {
    newKey: vi.fn(() => `k${++n}`),
    start: vi.fn(async () => ({ payment: payment(), replayed: false })),
    read: vi.fn(async () => payment()),
    open: vi.fn(async () => undefined),
    ...over,
  };
}

afterEach(() => {
  clearPayKeys();
  clearPendingPayments();
  clearReceiptWatch();
});

describe('runPayment', () => {
  it('opens the API link once, remembers the payment and goes to the status screen', async () => {
    const d = deps();
    expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
    expect(d.open).toHaveBeenCalledTimes(1);
    expect(d.open).toHaveBeenCalledWith('https://pay.example/c/1');
    expect(d.read).not.toHaveBeenCalled();
    expect(getPendingPayment()).toEqual({ paymentId: PAYMENT, invoiceId: INVOICE });
    markPaid(PAYMENT);
    expect(awaitingReceipt(INVOICE)).toEqual({ ...invoice, since: '2030-01-01T00:00:00Z' });
  });

  it('opens and remembers nothing for a link that is not https', async () => {
    const d = deps({ start: vi.fn(async () => ({ payment: payment({ checkoutUrl: 'http://pay.example/c/1' }), replayed: false })) });
    expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'unsafe' });
    expect(d.open).not.toHaveBeenCalled();
    expect(getPendingPayment()).toBeNull();
    expect(getLastPayment()).toBeNull();
  });

  it('still goes to the status screen when the page cannot be shown', async () => {
    const d = deps({
      open: vi.fn(async () => {
        throw new Error('no browser');
      }),
    });
    expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
  });

  describe('a replayed answer is read again before anything is opened', () => {
    const replay = vi.fn(async () => ({ payment: payment({ checkoutUrl: 'https://pay.example/old' }), replayed: true }));

    it('opens the link the payment has now, not the one of the copy', async () => {
      const d = deps({ start: replay, read: vi.fn(async () => payment({ checkoutUrl: 'https://pay.example/now' })) });
      await runPayment(payable, invoice, d);
      expect(d.read).toHaveBeenCalledWith(PAYMENT);
      expect(d.open).toHaveBeenCalledWith('https://pay.example/now');
    });

    it.each(['SUCCEEDED', 'FAILED', 'CANCELLED', 'REVERSED'])('opens nothing for a payment that is %s now', async (status) => {
      const d = deps({ start: replay, read: vi.fn(async () => payment({ status, checkoutUrl: 'https://pay.example/old' })) });
      expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
      expect(d.open).not.toHaveBeenCalled();
    });

    it('opens nothing when it cannot be read', async () => {
      const d = deps({
        start: replay,
        read: vi.fn(async () => {
          throw new ApiRequestError(undefined);
        }),
      });
      expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
      expect(d.open).not.toHaveBeenCalled();
    });
  });

  describe('the key across failures', () => {
    const keysOf = async (error: unknown) => {
      const keys: string[] = [];
      const d = deps({
        // The first start fails with `error`, the second succeeds.
        start: async (_payable, key) => {
          keys.push(key);
          if (keys.length === 1) throw error;
          return { payment: payment(), replayed: false };
        },
      });
      expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'failed', error });
      await runPayment(payable, invoice, d);
      return keys;
    };

    it('reuses it while the server says the same request is still running', async () => {
      expect(await keysOf(problem(409, 'idempotency.in_progress'))).toEqual(['k1', 'k1']);
    });
    it('reuses it after no answer', async () => {
      expect(await keysOf(new ApiRequestError(undefined))).toEqual(['k1', 'k1']);
    });
    it('makes a new one after another conflict', async () => {
      expect(await keysOf(problem(409, 'payment.in_progress'))).toEqual(['k1', 'k2']);
    });
  });

  describe('a start that finishes after sign-out is ignored', () => {
    it('touches nothing after the answer', async () => {
      const d = deps({
        start: vi.fn(async () => {
          endFeesEpoch();
          return { payment: payment(), replayed: false };
        }),
      });
      expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'ignored' });
      expect(d.open).not.toHaveBeenCalled();
      expect(getPendingPayment()).toBeNull();
    });

    it('says nothing about a failure', async () => {
      const d = deps({
        start: vi.fn(async () => {
          endFeesEpoch();
          throw new ApiRequestError(undefined);
        }),
      });
      expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'ignored' });
    });

    it('goes nowhere when the browser closes after sign-out', async () => {
      const d = deps({
        open: vi.fn(async () => {
          endFeesEpoch();
        }),
      });
      expect(await runPayment(payable, invoice, d)).toEqual({ kind: 'ignored' });
    });
  });
});
