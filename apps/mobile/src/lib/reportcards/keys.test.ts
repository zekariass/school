import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { REPORTCARDS_GC_MS, REPORTCARDS_ROOT, documentsKey, isPersistableReportcardsQuery, requestsKey } from './keys';

const KEYS = [documentsKey('s', undefined), documentsKey('s', 'st'), requestsKey('s', undefined), requestsKey('s', 'st')];

describe('isPersistableReportcardsQuery', () => {
  it('keeps every report card query out of the persisted cache: they describe a child', () => {
    for (const key of KEYS) expect(isPersistableReportcardsQuery(key)).toBe(false);
  });
  it('does not touch other queries', () => {
    expect(isPersistableReportcardsQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('the single persistence predicate of the app', () => {
  it('refuses every report card key', () => {
    for (const key of KEYS) expect(isPersistableQuery(key)).toBe(false);
  });
  it('still lets an unrelated key through', () => {
    expect(isPersistableQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('keys', () => {
  it('all sit under the private root', () => {
    for (const key of KEYS) expect(key[0]).toBe(REPORTCARDS_ROOT);
  });
  it("keeps a student's own reads apart from a child's, and a school's from another's", () => {
    expect(documentsKey('s', undefined)).not.toEqual(documentsKey('s', 'st'));
    expect(documentsKey('s', 'st')).not.toEqual(documentsKey('t', 'st'));
    expect(documentsKey('s', 'st')).not.toEqual(requestsKey('s', 'st'));
  });
  it('drops an unused list within minutes', () => {
    expect(REPORTCARDS_GC_MS).toBeLessThanOrEqual(5 * 60_000);
  });
});
