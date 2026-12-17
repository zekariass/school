import { afterEach, describe, expect, it } from 'vitest';

import { clearPayKeys, settlePayKey, takePayKey } from './pay-key';

const invoice = { payableType: 'SCHOOL_INVOICE', payableId: 'i-1' } as const;
const instalment = { payableType: 'SCHOOL_INVOICE_INSTALLMENT', payableId: 'n-1' } as const;

function counter() {
  let n = 0;
  return () => `key-${++n}`;
}

afterEach(() => clearPayKeys());

describe('the Idempotency-Key of starting a payment', () => {
  it('is the same for the same payable until the server answers (a double press cannot start two requests with two keys)', () => {
    const next = counter();
    expect(takePayKey(invoice, next)).toBe('key-1');
    expect(takePayKey(invoice, next)).toBe('key-1');
  });

  it('is kept after a failure without an answer (offline, timeout, 5xx, 503), also across a closed sheet or screen', () => {
    const next = counter();
    takePayKey(invoice, next);
    for (const status of [undefined, 500, 502, 503]) {
      settlePayKey(invoice, { ok: false, status });
      expect(takePayKey(invoice, next)).toBe('key-1');
    }
  });

  it('is kept while the server says the same request is still running (409 idempotency.in_progress)', () => {
    const next = counter();
    takePayKey(invoice, next);
    settlePayKey(invoice, { ok: false, status: 409, code: 'idempotency.in_progress' });
    expect(takePayKey(invoice, next)).toBe('key-1');
    settlePayKey(invoice, { ok: false, status: 409, code: 'payment.in_progress' });
    expect(takePayKey(invoice, next)).toBe('key-2');
  });

  it('is dropped after any other answer: a success, a refusal, a conflict, a rate limit', () => {
    const next = counter();
    let expected = 0;
    for (const result of [{ ok: true } as const, ...[400, 404, 409, 422, 429].map((status) => ({ ok: false as const, status }))]) {
      expect(takePayKey(invoice, next)).toBe(`key-${++expected}`);
      settlePayKey(invoice, result);
    }
  });

  it('belongs to one payable: an instalment, or another invoice, has its own', () => {
    const next = counter();
    expect(takePayKey(invoice, next)).toBe('key-1');
    expect(takePayKey(instalment, next)).toBe('key-2');
    expect(takePayKey({ ...invoice, payableId: 'i-2' }, next)).toBe('key-3');
    // and each stays its own
    expect(takePayKey(invoice, next)).toBe('key-1');
  });

  it('is forgotten at sign-out', () => {
    const next = counter();
    takePayKey(invoice, next);
    clearPayKeys();
    expect(takePayKey(invoice, next)).toBe('key-2');
  });

  it('settling a payable that has no key does nothing', () => {
    expect(() => settlePayKey(invoice, { ok: true })).not.toThrow();
  });
});
