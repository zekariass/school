import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';
import { lastStartedKind } from '@/lib/fees/last-started';
import { clearPayKeys } from '@/lib/fees/pay-key';
import type { PayDeps } from '@/lib/fees/pay-flow';
import { endFeesEpoch } from '@/lib/fees/session-epoch';
import type { Payment } from '@/lib/fees/types';

import { lessonPayable, runLessonPayment } from './pay-flow';
import { clearLessonPayments, getLastLessonPayment, rememberLessonPayment } from './pending';

const PAYMENT = '5b6e7f2a-0000-4000-8000-000000000001';
const BOOKING = '5b6e7f2a-0000-4000-8000-000000000002';

const payment = (over: Partial<Payment> = {}): Payment => ({
  id: PAYMENT,
  currencyCode: 'USD',
  expiresAt: '2030-01-01T00:00:00Z',
  initiatedAt: '2030-01-01T00:00:00Z',
  payableId: BOOKING,
  payableType: 'TUTORING_BOOKING',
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
  clearLessonPayments();
});

describe('paying a held lesson', () => {
  it('pays the booking as a tutoring booking and sends no amount, currency or provider', async () => {
    expect(lessonPayable(BOOKING)).toEqual({ payableType: 'TUTORING_BOOKING', payableId: BOOKING });
    const d = deps();
    await runLessonPayment(BOOKING, d);
    expect(d.start).toHaveBeenCalledWith({ payableType: 'TUTORING_BOOKING', payableId: BOOKING }, 'k1');
  });

  it('opens the API link once, remembers two ids and goes to the status screen, which asks the server', async () => {
    const d = deps();
    expect(await runLessonPayment(BOOKING, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
    expect(d.open).toHaveBeenCalledTimes(1);
    expect(d.open).toHaveBeenCalledWith('https://pay.example/c/1');
    expect(d.read).not.toHaveBeenCalled();
    const last = getLastLessonPayment();
    expect(last).toMatchObject({ paymentId: PAYMENT, bookingId: BOOKING });
    expect(Object.keys(last!).sort()).toEqual(['bookingId', 'paymentId']);
  });

  it('opens and remembers nothing for a link that is not https', async () => {
    const d = deps({ start: vi.fn(async () => ({ payment: payment({ checkoutUrl: 'http://pay.example/c/1' }), replayed: false })) });
    expect(await runLessonPayment(BOOKING, d)).toEqual({ kind: 'unsafe' });
    expect(d.open).not.toHaveBeenCalled();
    expect(getLastLessonPayment()).toBeNull();
  });

  it('still goes to the status screen when the page cannot be shown', async () => {
    const d = deps({
      open: vi.fn(async () => {
        throw new Error('no browser');
      }),
    });
    expect(await runLessonPayment(BOOKING, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
  });

  it('reads a replayed answer again before anything is opened, and opens nothing for a payment that is no longer open', async () => {
    const replay = vi.fn(async () => ({ payment: payment({ checkoutUrl: 'https://pay.example/old' }), replayed: true }));
    const now = deps({ start: replay, read: vi.fn(async () => payment({ checkoutUrl: 'https://pay.example/now' })) });
    await runLessonPayment(BOOKING, now);
    expect(now.open).toHaveBeenCalledWith('https://pay.example/now');
    const done = deps({ start: replay, read: vi.fn(async () => payment({ status: 'SUCCEEDED' })) });
    expect(await runLessonPayment(BOOKING, done)).toEqual({ kind: 'started', paymentId: PAYMENT });
    expect(done.open).not.toHaveBeenCalled();
  });

  it('shows the API\'s refusal (an expired hold, payments off) and starts nothing', async () => {
    const error = problem(409, 'tutoring.hold_expired');
    const d = deps({
      start: vi.fn(async () => {
        throw error;
      }),
    });
    expect(await runLessonPayment(BOOKING, d)).toEqual({ kind: 'failed', error });
    expect(d.open).not.toHaveBeenCalled();
    expect(getLastLessonPayment()).toBeNull();
  });

  describe('the key across failures', () => {
    const keysOf = async (error: unknown) => {
      const keys: string[] = [];
      const d = deps({
        start: async (_payable, key) => {
          keys.push(key);
          if (keys.length === 1) throw error;
          return { payment: payment(), replayed: false };
        },
      });
      await runLessonPayment(BOOKING, d);
      await runLessonPayment(BOOKING, d);
      return keys;
    };
    it('is reused while the server says the same request is still running, and after no answer', async () => {
      expect(await keysOf(problem(409, 'idempotency.in_progress'))).toEqual(['k1', 'k1']);
      clearPayKeys();
      expect(await keysOf(new ApiRequestError(undefined))).toEqual(['k1', 'k1']);
    });
    it('is renewed after any other answer', async () => {
      expect(await keysOf(problem(409, 'tutoring.hold_expired'))).toEqual(['k1', 'k2']);
    });
  });

  it('does nothing after a sign-out, however far it had got', async () => {
    const afterAnswer = deps({
      start: vi.fn(async () => {
        endFeesEpoch();
        return { payment: payment(), replayed: false };
      }),
    });
    expect(await runLessonPayment(BOOKING, afterAnswer)).toEqual({ kind: 'ignored' });
    expect(afterAnswer.open).not.toHaveBeenCalled();
    expect(getLastLessonPayment()).toBeNull();

    const afterBrowser = deps({
      open: vi.fn(async () => {
        endFeesEpoch();
      }),
    });
    expect(await runLessonPayment(BOOKING, afterBrowser)).toEqual({ kind: 'ignored' });
  });
});

describe('the lesson payment this phone started last', () => {
  it('refuses anything that is not two ids and is dropped on request', () => {
    rememberLessonPayment({ paymentId: 'x', bookingId: BOOKING });
    expect(getLastLessonPayment()).toBeNull();
    rememberLessonPayment({ paymentId: PAYMENT, bookingId: 'x' });
    expect(getLastLessonPayment()).toBeNull();
    rememberLessonPayment({ paymentId: PAYMENT, bookingId: BOOKING });
    expect(getLastLessonPayment()).toEqual({ paymentId: PAYMENT, bookingId: BOOKING });
    expect(lastStartedKind()).toBe('lesson');
    clearLessonPayments();
    expect(getLastLessonPayment()).toBeNull();
    expect(lastStartedKind()).toBeNull();
  });
});
