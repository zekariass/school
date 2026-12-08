import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { EXAMS_ROOT, EXAM_CARDS_MAX_PAGES, examCardsKey, examProbeKey, isPersistableExamQuery, nextExamCardsPage } from './keys';

describe('exam queries', () => {
  it('are never written to the persisted cache', () => {
    for (const key of [examCardsKey('s'), examProbeKey('s'), [EXAMS_ROOT], [EXAMS_ROOT, 'anything', 'else']]) {
      expect(isPersistableExamQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
    expect(isPersistableExamQuery(['classes', 'mine'])).toBe(true);
  });

  it('pages within a bound', () => {
    expect(nextExamCardsPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextExamCardsPage({ nextCursor: 'c' }, EXAM_CARDS_MAX_PAGES)).toBeUndefined();
    expect(nextExamCardsPage({}, 1)).toBeUndefined();
  });
});
