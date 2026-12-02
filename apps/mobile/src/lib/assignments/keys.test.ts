import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import {
  ASSIGNMENTS_MAX_PAGES,
  ASSIGNMENTS_PAGE_SIZE,
  assignmentKey,
  attemptsKey,
  classListKey,
  isPersistableAssignmentQuery,
  nextAssignmentsPage,
  probeKey,
  rosterKey,
  studentListKey,
} from './keys';

const KEYS = [
  classListKey('s', 'c', null),
  classListKey('s', 'c', 'PUBLISHED'),
  studentListKey('s', 'st'),
  probeKey('s', 'st'),
  assignmentKey('s', 'a'),
  attemptsKey('s', 'a', 'st'),
  rosterKey('s', 'a'),
];

describe('isPersistableAssignmentQuery', () => {
  it('keeps every assignments query out of the persisted cache: work and feedback describe children', () => {
    for (const key of KEYS) expect(isPersistableAssignmentQuery(key)).toBe(false);
  });
  it('does not touch other queries', () => {
    expect(isPersistableAssignmentQuery(['classes', 'mine'])).toBe(true);
    expect(isPersistableAssignmentQuery(['portfolio', 'mine'])).toBe(true);
  });
});

describe('the single persistence predicate of the app', () => {
  it('refuses every assignments key', () => {
    for (const key of KEYS) expect(isPersistableQuery(key)).toBe(false);
  });
  it('still accepts an ordinary one', () => {
    expect(isPersistableQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('paging', () => {
  it('asks a small page (bounded memory)', () => {
    expect(ASSIGNMENTS_PAGE_SIZE).toBeLessThanOrEqual(50);
  });
  it('follows the cursor and stops at the end or at the bound', () => {
    expect(nextAssignmentsPage({ nextCursor: 'c2' }, 1)).toBe('c2');
    expect(nextAssignmentsPage({}, 1)).toBeUndefined();
    expect(nextAssignmentsPage({ nextCursor: '' }, 1)).toBeUndefined();
    expect(nextAssignmentsPage({ nextCursor: 'c9' }, ASSIGNMENTS_MAX_PAGES)).toBeUndefined();
  });
});
