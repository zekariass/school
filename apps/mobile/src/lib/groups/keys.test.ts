import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';
import { TUTORING_GC_MS, isPersistableTutoringQuery } from '@/lib/tutoring/keys';

import { GROUPS_GC_MS, GROUPS_MAX_PAGES, GROUPS_PAGE, GROUP_CHECK_MS, GROUP_POLL_MS, gk, nextGroupPage } from './keys';

describe('group class query keys', () => {
  const all = [
    gk.root,
    gk.search({}),
    gk.search({ q: 'maths', subjectId: 's', ageGroup: 'ADULT' }),
    gk.classOne('c'),
    gk.enrolments('UPCOMING'),
    gk.enrolments('PAST'),
    gk.enrolmentsRoot,
    gk.enrolment('e'),
    gk.places('UPCOMING'),
    gk.places('PAST'),
    gk.placesRoot,
    gk.place('p'),
    gk.probe,
    gk.mine,
    gk.mySection('s'),
  ];

  it('live under the memory-only tutoring root, so none is ever written to the phone', () => {
    for (const key of all) {
      expect(key[0]).toBe('tutoring');
      expect(isPersistableTutoringQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('are removed with the rest of the tutoring memory (one prefix covers every one of them)', () => {
    for (const key of all) expect(key.slice(0, 2)).toEqual(['tutoring', 'groups']);
    expect(gk.enrolment('x').slice(0, 2)).toEqual([...gk.root]);
    expect(gk.enrolments('PAST').slice(0, gk.enrolmentsRoot.length)).toEqual([...gk.enrolmentsRoot]);
  });

  it('hold ids, a scope and the search\'s own numbers: never a name, a time or a word of a child', () => {
    expect(gk.enrolment('11111111-1111-1111-1111-111111111111')).toEqual(['tutoring', 'groups', 'enrolment', '11111111-1111-1111-1111-111111111111']);
    expect(gk.enrolments('PAST')).toEqual(['tutoring', 'groups', 'enrolments', 'PAST']);
    expect(gk.mySection('s')).toEqual(['tutoring', 'groups', 'section', 's']);
  });

  it('keep data only briefly and read it on a bounded, polite schedule', () => {
    expect(GROUPS_GC_MS).toBe(TUTORING_GC_MS);
    expect(GROUPS_GC_MS).toBeLessThanOrEqual(5 * 60_000);
    expect(GROUP_POLL_MS).toBeGreaterThanOrEqual(30_000);
    expect(GROUP_CHECK_MS).toBeGreaterThanOrEqual(5_000);
    expect(GROUPS_PAGE).toBeLessThanOrEqual(100);
  });

  it('pages by cursor and stops at the page limit', () => {
    expect(nextGroupPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextGroupPage({}, 1)).toBeUndefined();
    expect(nextGroupPage({ nextCursor: 'c' }, GROUPS_MAX_PAGES)).toBeUndefined();
  });
});
