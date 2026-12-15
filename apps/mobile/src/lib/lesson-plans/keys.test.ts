import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { LESSON_PLANS_GC_MS, LESSON_PLANS_MAX_PAGES, LESSON_PLANS_ROOT, capabilitiesKey, isPersistableLessonPlanQuery, listKey, nextLessonPlanPage, planKey } from './keys';

const KEYS = [
  capabilitiesKey('s'),
  listKey('s', 'MINE'),
  listKey('s', 'TO_REVIEW'),
  planKey('s', 'p'),
  [LESSON_PLANS_ROOT, 'plan-any', 'p', 's1,s2'] as const,
];

describe('the lesson-plan query keys', () => {
  it('all sit under one root', () => {
    for (const key of KEYS) expect(key[0]).toBe(LESSON_PLANS_ROOT);
  });

  it('keeps every one of them out of the persisted cache (a teacher’s plans and a reviewer’s comments are private)', () => {
    for (const key of KEYS) {
      expect(isPersistableLessonPlanQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });

  it('leaves other roots alone', () => {
    expect(isPersistableLessonPlanQuery(['classes'])).toBe(true);
  });

  it('forgets an unused plan within minutes', () => {
    expect(LESSON_PLANS_GC_MS).toBeLessThanOrEqual(5 * 60_000);
  });

  it('bounds the pages kept per list', () => {
    expect(nextLessonPlanPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextLessonPlanPage({ nextCursor: 'c' }, LESSON_PLANS_MAX_PAGES)).toBeUndefined();
    expect(nextLessonPlanPage({}, 1)).toBeUndefined();
  });
});
