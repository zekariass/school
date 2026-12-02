import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { TIMETABLE_GC_MS, TIMETABLE_ROOT, capabilitiesKey, classWeekKey, isPersistableTimetableQuery, myWeekKey } from './keys';

const KEYS = [capabilitiesKey('s'), myWeekKey('s', null, '2026-11-30'), myWeekKey('s', 'child', '2026-11-30'), classWeekKey('s', 'c', '2026-11-30')];

describe('the timetable query keys', () => {
  it('all sit under one root', () => {
    for (const key of KEYS) expect(key[0]).toBe(TIMETABLE_ROOT);
  });

  it('keeps every one of them out of the persisted cache (lessons are personal data)', () => {
    for (const key of KEYS) {
      expect(isPersistableTimetableQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('leaves other roots alone', () => {
    expect(isPersistableTimetableQuery(['classes'])).toBe(true);
  });

  it('distinguishes a child’s week from the person’s own', () => {
    expect(myWeekKey('s', null, 'd')).not.toEqual(myWeekKey('s', 'child', 'd'));
  });

  it('forgets an unused week within minutes', () => {
    expect(TIMETABLE_GC_MS).toBeLessThanOrEqual(5 * 60_000);
  });
});
