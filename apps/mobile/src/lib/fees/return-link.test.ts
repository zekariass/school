import { describe, expect, it } from 'vitest';

import { PAYMENT_RETURNED_ROUTE, paymentReturnRoute } from './return-link';

describe('paymentReturnRoute', () => {
  it('opens the status screen for the provider return address, with or without a language', () => {
    expect(paymentReturnRoute('https://school.example/payments/return')).toBe(PAYMENT_RETURNED_ROUTE);
    expect(paymentReturnRoute('https://school.example/en/payments/return/')).toBe(PAYMENT_RETURNED_ROUTE);
    expect(paymentReturnRoute('/am/payments/return')).toBe(PAYMENT_RETURNED_ROUTE);
    expect(paymentReturnRoute('school://payments/return')).toBe(PAYMENT_RETURNED_ROUTE);
  });

  it('never carries what the provider appended: the route has no query', () => {
    const route = paymentReturnRoute('https://school.example/payments/return?tx_ref=abc&status=success#done');
    expect(route).toBe(PAYMENT_RETURNED_ROUTE);
    expect(route).not.toMatch(/[?#=]/);
  });

  it('leaves every other link alone', () => {
    expect(paymentReturnRoute('school://notifications')).toBeNull();
    expect(paymentReturnRoute('https://school.example/payments/return/extra')).toBeNull();
    expect(paymentReturnRoute('https://school.example/payments')).toBeNull();
    expect(paymentReturnRoute('https://school.example/xx/payments/return')).toBeNull();
    expect(paymentReturnRoute('/fees/invoices/1')).toBeNull();
    expect(paymentReturnRoute('')).toBeNull();
  });
});
