import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';
import { isPersistableTutoringQuery, TUTORING_GC_MS } from '@/lib/tutoring/keys';

import { HOME_MAX_PAGES, HOME_PAGE, HOME_POLL_MS, hk, nextHomePage } from './keys';

describe('home request query keys', () => {
  const all = [hk.root, hk.family, hk.familyList(undefined), hk.familyList('PROPOSED'), hk.familyProbe, hk.familyOne('r'), hk.tutor, hk.tutorList('ACCEPTED'), hk.tutorOne('r')];

  it('live under the memory-only tutoring root, so none is ever written to the phone', () => {
    for (const key of all) {
      expect(key[0]).toBe('tutoring');
      expect(isPersistableTutoringQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('are removed with the rest of the tutoring memory (one prefix covers every one of them)', () => {
    for (const key of all) expect(key.slice(0, 2)).toEqual(['tutoring', 'home']);
    expect(hk.family.slice(0, hk.root.length)).toEqual([...hk.root]);
    expect(hk.tutorOne('x').slice(0, hk.tutor.length)).toEqual([...hk.tutor]);
  });

  it('hold ids and a status only: never a name, a time, a word of the family or an address', () => {
    expect(hk.familyOne('11111111-1111-1111-1111-111111111111')).toEqual(['tutoring', 'home', 'family', 'one', '11111111-1111-1111-1111-111111111111']);
    expect(hk.familyList('PROPOSED')).toEqual(['tutoring', 'home', 'family', 'list', 'PROPOSED']);
    expect(JSON.stringify(all)).not.toMatch(/address/i);
  });

  it('keep requests only briefly in memory and read them on a bounded, polite schedule', () => {
    expect(TUTORING_GC_MS).toBeLessThanOrEqual(5 * 60_000);
    expect(HOME_POLL_MS).toBeGreaterThanOrEqual(30_000);
    expect(HOME_PAGE).toBeLessThanOrEqual(100);
  });

  it('page by cursor and stop at the page limit', () => {
    expect(nextHomePage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextHomePage({}, 1)).toBeUndefined();
    expect(nextHomePage({ nextCursor: 'c' }, HOME_MAX_PAGES)).toBeUndefined();
  });
});
