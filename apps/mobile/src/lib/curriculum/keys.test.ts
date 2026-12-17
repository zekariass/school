import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { CURRICULUM_GC_MS, CURRICULUM_MAX_PAGES, CURRICULUM_ROOT, browseLevelsKey, browseObjectivesKey, browseSubjectsKey, browseTopicsKey, browseVersionsKey, capabilitiesKey, evidenceKey, isPersistableCurriculumQuery, masteryKey, nextCurriculumPage, objectiveSearchKey, progressAvailabilityKey } from './keys';

const KEYS = [capabilitiesKey('s'), masteryKey('s', 'st'), evidenceKey('s', 'st'), progressAvailabilityKey('s', 'st'), objectiveSearchKey('s', 'fraction'), browseVersionsKey('s'), browseSubjectsKey('s', 'v'), browseLevelsKey('s', 'v'), browseTopicsKey('s', 'v', 'sub', 'lvl', null), browseTopicsKey('s', 'v', 'sub', 'lvl', 't'), browseObjectivesKey('s', 'v', 't')];

describe('isPersistableCurriculumQuery', () => {
  it('keeps every curriculum query out of the persisted cache: they describe a child', () => {
    for (const key of KEYS) expect(isPersistableCurriculumQuery(key)).toBe(false);
  });
  it('does not touch other queries', () => {
    expect(isPersistableCurriculumQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('the single persistence predicate of the app', () => {
  it('refuses every curriculum key', () => {
    for (const key of KEYS) expect(isPersistableQuery(key)).toBe(false);
  });
  it('still lets an unrelated key through', () => {
    expect(isPersistableQuery(['classes', 'mine'])).toBe(true);
  });
});

describe('keys', () => {
  it('all sit under the private root', () => {
    for (const key of KEYS) expect(key[0]).toBe(CURRICULUM_ROOT);
  });
  it('keep one child apart from another, one school from another, and levels from evidence', () => {
    expect(masteryKey('s', 'a')).not.toEqual(masteryKey('s', 'b'));
    expect(masteryKey('s', 'a')).not.toEqual(masteryKey('t', 'a'));
    expect(masteryKey('s', 'a')).not.toEqual(evidenceKey('s', 'a'));
    expect(masteryKey('s', 'a')).not.toEqual(progressAvailabilityKey('s', 'a'));
  });
  it('drop an unused list within minutes', () => {
    expect(CURRICULUM_GC_MS).toBeLessThanOrEqual(5 * 60_000);
  });
});

describe('nextCurriculumPage', () => {
  it('follows the cursor until the last page', () => {
    expect(nextCurriculumPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextCurriculumPage({}, 1)).toBeUndefined();
    expect(nextCurriculumPage({ nextCursor: '' }, 1)).toBeUndefined();
  });
  it('stops at the bound of pages kept in memory', () => {
    expect(nextCurriculumPage({ nextCursor: 'c' }, CURRICULUM_MAX_PAGES)).toBeUndefined();
  });
});
