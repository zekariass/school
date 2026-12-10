import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { SAVED_MAX_PAGES, SAVED_PAGE_SIZE, TUTORING_ROOT, isPersistableTutoringQuery, learnersKey, ownPreviewKey, ownProfileKey, ownServicesKey, savedKey, slotsKey, timeOffKey, tutorCapabilitiesKey } from './keys';

describe('tutor marketplace queries', () => {
  const keys = [learnersKey, savedKey, slotsKey('t', 's', 30, '2026-12-12T00:00:00.000Z'), tutorCapabilitiesKey, ownProfileKey, ownPreviewKey, ownServicesKey, timeOffKey];

  it('all sit under the one root', () => {
    for (const key of keys) expect(key[0]).toBe(TUTORING_ROOT);
  });

  it('are never written to the persisted cache (children\'s first names, ages and grades, a tutor\'s free times)', () => {
    for (const key of keys) {
      expect(isPersistableTutoringQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('leave the other roots alone', () => {
    expect(isPersistableTutoringQuery(['notifications', 'list'])).toBe(true);
  });

  it('read the saved list whole in a few bounded calls (at most the API\'s 200)', () => {
    expect(SAVED_PAGE_SIZE).toBeLessThanOrEqual(100);
    expect(SAVED_PAGE_SIZE * SAVED_MAX_PAGES).toBeGreaterThanOrEqual(200);
  });
});
