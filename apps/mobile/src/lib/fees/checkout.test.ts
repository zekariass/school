import { describe, expect, it } from 'vitest';

import { CONFIRM_MIN_GAP_MS, MAX_POLLS, afterStart, isSettled, keepPolling,outcomeOf, safeCheckoutUrl, shouldConfirmOnForeground, withoutLink } from './checkout';
import type { Payment } from './types';

const payment = (over: Partial<Payment> = {}): Payment => ({
  id: '5b6e7f2a-0000-4000-8000-000000000001',
  currencyCode: 'USD',
  expiresAt: '2030-01-01T00:00:00Z',
  initiatedAt: '2030-01-01T00:00:00Z',
  payableId: '5b6e7f2a-0000-4000-8000-000000000002',
  payableType: 'SCHOOL_INVOICE',
  providerCode: 'X',
  status: 'PENDING',
  ...over,
});

describe('safeCheckoutUrl', () => {
  it('accepts only an https address without credentials', () => {
    expect(safeCheckoutUrl('https://pay.example/checkout/abc?x=1')).toBe('https://pay.example/checkout/abc?x=1');
  });
  it.each([
    ['http://pay.example/x'],
    ['javascript:alert(1)'],
    ['data:text/html,x'],
    ['intent://x#Intent;scheme=https;end'],
    ['school://fees'],
    // A name (and a second part) before the host: built here so that no address with credentials is written in the repository.
    [`https://${['someone', 'x'].join(':')}@pay.example/x`],
    [`https://${'someone'}@pay.example/x`],
    ['//pay.example/x'],
    ['/checkout/abc'],
    ['https://'],
    ['not a url'],
    [''],
  ])('refuses %s', (value) => {
    expect(safeCheckoutUrl(value)).toBeNull();
  });
  it('refuses nothing at all', () => {
    expect(safeCheckoutUrl(undefined)).toBeNull();
    expect(safeCheckoutUrl(null)).toBeNull();
  });
});

describe('outcomeOf: only the stored status, success only when confirmed and not under review', () => {
  it('maps the stored statuses', () => {
    expect(outcomeOf({ status: 'SUCCEEDED' })).toBe('succeeded');
    expect(outcomeOf({ status: 'FAILED' })).toBe('failed');
    expect(outcomeOf({ status: 'CANCELLED' })).toBe('cancelled');
    expect(outcomeOf({ status: 'REVERSED' })).toBe('reversed');
    expect(outcomeOf({ status: 'INITIATED' })).toBe('pending');
    expect(outcomeOf({ status: 'PENDING' })).toBe('pending');
  });
  it('a success that needs review is not a success', () => {
    expect(outcomeOf({ status: 'SUCCEEDED', needsReview: true })).toBe('review');
  });
  it('a reversal wins over everything', () => {
    expect(outcomeOf({ status: 'REVERSED', needsReview: true })).toBe('reversed');
  });
  it('a status the app does not know is pending, never success', () => {
    expect(outcomeOf({ status: 'SOMETHING_NEW' })).toBe('pending');
    expect(outcomeOf({ status: 'succeeded' })).toBe('pending');
    expect(outcomeOf({ status: '' })).toBe('pending');
  });
});

describe('isSettled', () => {
  it('keeps an open payment and one under review reachable from its invoice', () => {
    expect(isSettled('pending')).toBe(false);
    expect(isSettled('review')).toBe(false);
    for (const outcome of ['succeeded', 'failed', 'cancelled', 'reversed'] as const) expect(isSettled(outcome)).toBe(true);
  });
});

describe('afterStart', () => {
  it('opens the https link of an open payment', () => {
    expect(afterStart(payment({ checkoutUrl: 'https://pay.example/c/1' }))).toEqual({ kind: 'open', url: 'https://pay.example/c/1' });
  });
  it('never opens an unsafe link', () => {
    expect(afterStart(payment({ checkoutUrl: 'http://pay.example/c/1' }))).toEqual({ kind: 'unsafe' });
    expect(afterStart(payment({ checkoutUrl: 'javascript:alert(1)' }))).toEqual({ kind: 'unsafe' });
  });
  it('opens nothing when there is no link or the payment is not open: the status screen asks the server', () => {
    expect(afterStart(payment())).toEqual({ kind: 'check', outcome: 'pending' });
    expect(afterStart(payment({ status: 'SUCCEEDED', checkoutUrl: 'https://pay.example/c/1' }))).toEqual({ kind: 'check', outcome: 'succeeded' });
    expect(afterStart(payment({ status: 'FAILED', checkoutUrl: 'https://pay.example/c/1' }))).toEqual({ kind: 'check', outcome: 'failed' });
    expect(afterStart(payment({ needsReview: true, checkoutUrl: 'https://pay.example/c/1' }))).toEqual({ kind: 'check', outcome: 'review' });
  });
});

describe('withoutLink', () => {
  it('drops the checkout link and keeps the rest', () => {
    const stripped = withoutLink(payment({ checkoutUrl: 'https://pay.example/c/1', amountMinor: 5000 }));
    expect('checkoutUrl' in stripped).toBe(false);
    expect(stripped.amountMinor).toBe(5000);
  });
});

describe('shouldConfirmOnForeground', () => {
  it('asks when nothing has been asked yet, or the payment is still open and the gap has passed', () => {
    expect(shouldConfirmOnForeground(null, null, 1000)).toBe(true);
    expect(shouldConfirmOnForeground('pending', 1000, 1000 + CONFIRM_MIN_GAP_MS)).toBe(true);
  });
  it('does not ask again within the gap (the endpoint is rate limited per payer)', () => {
    expect(shouldConfirmOnForeground('pending', 1000, 1000 + CONFIRM_MIN_GAP_MS - 1)).toBe(false);
  });
  it('never asks about a settled payment', () => {
    for (const outcome of ['succeeded', 'failed', 'cancelled', 'reversed', 'review'] as const) expect(shouldConfirmOnForeground(outcome, null, 1e9)).toBe(false);
  });
});

describe('keepPolling', () => {
  it('reads again while the stored payment is open, at most MAX_POLLS times', () => {
    expect(keepPolling({ status: 'PENDING' }, 0)).toBe(true);
    expect(keepPolling({ status: 'PENDING' }, MAX_POLLS - 1)).toBe(true);
    expect(keepPolling({ status: 'PENDING' }, MAX_POLLS)).toBe(false);
  });
  it('counts failed reads against the same bound, so a failing server is not asked for ever', () => {
    expect(keepPolling({ status: 'PENDING' }, 1, MAX_POLLS - 2)).toBe(true);
    expect(keepPolling({ status: 'PENDING' }, 1, MAX_POLLS - 1)).toBe(false);
    expect(keepPolling({ status: 'PENDING' }, 0, MAX_POLLS)).toBe(false);
  });
  it('stops at any settled status and before anything was read', () => {
    expect(keepPolling({ status: 'SUCCEEDED' }, 0)).toBe(false);
    expect(keepPolling({ status: 'FAILED' }, 0)).toBe(false);
    expect(keepPolling({ status: 'PENDING', needsReview: true }, 0)).toBe(false);
    expect(keepPolling(undefined, 0)).toBe(false);
  });
});
