import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { TUTOR_MAX_PAGES, areasKey, capabilitiesKey, countriesKey, curriculumKey, languagesKey, nextTutorPage, profileKey, searchKey } from './keys';

describe('tutor directory queries', () => {
  it('are never written to the persisted cache', () => {
    for (const key of [capabilitiesKey, searchKey({ q: 'x' }), profileKey('t'), areasKey(undefined), curriculumKey, languagesKey, countriesKey]) {
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('pages within a bound', () => {
    expect(nextTutorPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextTutorPage({ nextCursor: 'c' }, TUTOR_MAX_PAGES)).toBeUndefined();
    expect(nextTutorPage({}, 1)).toBeUndefined();
  });
});
