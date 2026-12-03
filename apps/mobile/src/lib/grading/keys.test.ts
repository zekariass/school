import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import {
  GRADING_MAX_PAGES,
  GRADING_PAGE_SIZE,
  capabilitiesKey,
  isPersistableGradingQuery,
  nextGradingPage,
  periodGradesKey,
  periodResultsKey,
  resultsKey,
} from './keys';

const KEYS = [capabilitiesKey('s'), resultsKey('s', undefined), resultsKey('s', 'st'), periodGradesKey('s', 'st'), periodResultsKey('s', undefined)];

describe('isPersistableGradingQuery', () => {
  it('keeps every grading query out of the persisted cache: marks describe children', () => {
    for (const key of KEYS) expect(isPersistableGradingQuery(key)).toBe(false);
  });
  it('does not touch other queries', () => {
    expect(isPersistableGradingQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('the single persistence predicate of the app', () => {
  it('refuses every grading key', () => {
    for (const key of KEYS) expect(isPersistableQuery(key)).toBe(false);
  });
});

describe('keys', () => {
  it("keeps a student's own reads apart from a child's", () => {
    expect(resultsKey('s', undefined)).not.toEqual(resultsKey('s', 'st'));
  });
});

describe('paging', () => {
  it('asks a small page (bounded memory)', () => {
    expect(GRADING_PAGE_SIZE).toBeLessThanOrEqual(50);
  });
  it('follows the cursor and stops at the end or at the bound', () => {
    expect(nextGradingPage({ nextCursor: 'c2' }, 1)).toBe('c2');
    expect(nextGradingPage({}, 1)).toBeUndefined();
    expect(nextGradingPage({ nextCursor: 'c9' }, GRADING_MAX_PAGES)).toBeUndefined();
  });
});
