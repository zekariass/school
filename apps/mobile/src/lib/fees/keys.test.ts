import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import {
  FEES_MAX_PAGES,
  FEES_PAGE_SIZE,
  balancesKey,
  confirmKey,
  creditsKey,
  currencyUnitsKey,
  invoiceKey,
  invoicesKey,
  isPersistableFeesQuery,
  isRefreshableFeesQuery,
  nextFeesPage,
  paymentKey,
  probeKey,
  receiptKey,
  receiptWatchKey,
  receiptsKey,
} from './keys';

const KEYS = [balancesKey, invoicesKey(null), invoicesKey('s'), invoiceKey('i'), receiptsKey(null), receiptsKey('s'), receiptKey('r'), probeKey(null), probeKey('s'), paymentKey('p'), confirmKey('p'), creditsKey(null), creditsKey('s')];

describe('isPersistableFeesQuery', () => {
  it('keeps every fees query out of the persisted cache: what a family owes and paid is private', () => {
    for (const key of KEYS) expect(isPersistableFeesQuery(key)).toBe(false);
  });
  it('does not touch other queries', () => {
    expect(isPersistableFeesQuery(['classes', 'mine'])).toBe(true);
    expect(isPersistableFeesQuery(['family', 'children'])).toBe(true);
  });
});

describe('the single persistence predicate of the app', () => {
  it('refuses every fees key', () => {
    for (const key of KEYS) expect(isPersistableQuery(key)).toBe(false);
  });
  it('still accepts an ordinary one', () => {
    expect(isPersistableQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('refreshing the fees', () => {
  it('reaches every list and page but never the payment status or its confirmation (that would ask the provider again, in a loop)', () => {
    for (const key of [balancesKey, invoicesKey(null), invoiceKey('i'), receiptsKey('s'), receiptKey('r'), probeKey(null), creditsKey(null)]) expect(isRefreshableFeesQuery(key)).toBe(true);
    expect(isRefreshableFeesQuery(paymentKey('p'))).toBe(false);
    expect(isRefreshableFeesQuery(confirmKey('p'))).toBe(false);
    expect(isRefreshableFeesQuery(['classes', 'mine'])).toBe(false);
  });
  it('keeps the confirmation out of the persisted cache too', () => {
    expect(isPersistableQuery(confirmKey('p'))).toBe(false);
  });
  it('keeps the receipts watched after a payment private and refreshable', () => {
    expect(isPersistableQuery(receiptWatchKey('s'))).toBe(false);
    expect(isRefreshableFeesQuery(receiptWatchKey('s'))).toBe(true);
  });
  it('treats the currency decimals as public reference data, outside the private root', () => {
    expect(currencyUnitsKey[0]).not.toBe('fees');
  });
});

describe('paging', () => {
  it('asks a small page (bounded memory)', () => {
    expect(FEES_PAGE_SIZE).toBeLessThanOrEqual(50);
  });
  it('follows the cursor and stops at the end or at the bound', () => {
    expect(nextFeesPage({ nextCursor: 'c2' }, 1)).toBe('c2');
    expect(nextFeesPage({}, 1)).toBeUndefined();
    expect(nextFeesPage({ nextCursor: '' }, 1)).toBeUndefined();
    expect(nextFeesPage({ nextCursor: 'c9' }, FEES_MAX_PAGES)).toBeUndefined();
  });
});
