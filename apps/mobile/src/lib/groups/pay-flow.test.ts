import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';
import { lastStartedKind } from '@/lib/fees/last-started';
import { clearPayKeys } from '@/lib/fees/pay-key';
import type { PayDeps } from '@/lib/fees/pay-flow';
import { endFeesEpoch } from '@/lib/fees/session-epoch';
import type { Payment } from '@/lib/fees/types';
import { clearLessonPayments, getLastLessonPayment } from '@/lib/lessons/pending';

import { groupPayable, runGroupPayment } from './pay-flow';
import { clearGroupPayments, getLastGroupPayment, rememberGroupPayment } from './pending';

const PAYMENT = '6c7f8a3b-0000-4000-8000-000000000001';
const ENROLMENT = '6c7f8a3b-0000-4000-8000-000000000002';

const payment = (over: Partial<Payment> = {}): Payment => ({
  id: PAYMENT,
  currencyCode: 'USD',
  expiresAt: '2030-01-01T00:00:00Z',
  initiatedAt: '2030-01-01T00:00:00Z',
  payableId: ENROLMENT,
  payableType: 'GROUP_ENROLMENT',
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
  clearGroupPayments();
  clearLessonPayments();
});

describe('paying a held group-class place', () => {
  it('pays the enrolment as a GROUP_ENROLMENT and sends no amount, currency or provider', async () => {
    expect(groupPayable(ENROLMENT)).toEqual({ payableType: 'GROUP_ENROLMENT', payableId: ENROLMENT });
    const d = deps();
    await runGroupPayment(ENROLMENT, d);
    expect(d.start).toHaveBeenCalledWith({ payableType: 'GROUP_ENROLMENT', payableId: ENROLMENT }, 'k1');
  });

  it('opens the API link once, remembers two ids (kind "group") and goes to the status screen, which asks the server', async () => {
    const d = deps();
    expect(await runGroupPayment(ENROLMENT, d)).toEqual({ kind: 'started', paymentId: PAYMENT });
    expect(d.open).toHaveBeenCalledTimes(1);
    expect(d.open).toHaveBeenCalledWith('https://pay.example/c/1');
    const last = getLastGroupPayment();
    expect(last).toEqual({ paymentId: PAYMENT, enrolmentId: ENROLMENT });
    expect(Object.keys(last!).sort()).toEqual(['enrolmentId', 'paymentId']);
    expect(lastStartedKind()).toBe('group');
    // The lesson's store is untouched: the way back goes by the kind of the payment started last.
    expect(getLastLessonPayment()).toBeNull();
  });

  it('opens and remembers nothing for a link that is not https', async () => {
    const d = deps({ start: vi.fn(async () => ({ payment: payment({ checkoutUrl: 'http://pay.example/c/1' }), replayed: false })) });
    expect(await runGroupPayment(ENROLMENT, d)).toEqual({ kind: 'unsafe' });
    expect(d.open).not.toHaveBeenCalled();
    expect(getLastGroupPayment()).toBeNull();
  });

  it('keeps the start\'s key after no answer and renews it after any answer the server gave', async () => {
    const down = deps({
      start: vi.fn(async () => {
        throw new ApiRequestError(undefined);
      }),
    });
    expect((await runGroupPayment(ENROLMENT, down)).kind).toBe('failed');
    const again = deps({ newKey: vi.fn(() => 'k-new'), start: vi.fn(async () => ({ payment: payment(), replayed: false })) });
    await runGroupPayment(ENROLMENT, again);
    expect(again.start).toHaveBeenCalledWith(groupPayable(ENROLMENT), 'k1');

    const refused = deps({
      start: vi.fn(async () => {
        throw problem(409, 'tutoring.payments_disabled');
      }),
    });
    await runGroupPayment(ENROLMENT, refused);
    const next = deps({ newKey: vi.fn(() => 'k-fresh') });
    await runGroupPayment(ENROLMENT, next);
    expect(next.start).toHaveBeenCalledWith(groupPayable(ENROLMENT), 'k-fresh');
  });

  it('does nothing when the session ended while it ran', async () => {
    const d = deps({
      start: vi.fn(async () => {
        endFeesEpoch();
        return { payment: payment(), replayed: false };
      }),
    });
    expect(await runGroupPayment(ENROLMENT, d)).toEqual({ kind: 'ignored' });
    expect(getLastGroupPayment()).toBeNull();
  });
});

describe('the group payment this phone started last', () => {
  it('refuses anything that is not two ids and is dropped on request (sign-out calls it through `clearTutoringMemory`, see the privacy test)', () => {
    rememberGroupPayment({ paymentId: 'x', enrolmentId: ENROLMENT });
    expect(getLastGroupPayment()).toBeNull();
    rememberGroupPayment({ paymentId: PAYMENT, enrolmentId: 'x' });
    expect(getLastGroupPayment()).toBeNull();
    rememberGroupPayment({ paymentId: PAYMENT, enrolmentId: ENROLMENT });
    expect(getLastGroupPayment()).toEqual({ paymentId: PAYMENT, enrolmentId: ENROLMENT });
    clearGroupPayments();
    expect(getLastGroupPayment()).toBeNull();
    expect(lastStartedKind()).toBeNull();
  });
});
