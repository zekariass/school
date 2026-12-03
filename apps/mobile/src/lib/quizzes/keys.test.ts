import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { QUIZ_CARDS_MAX_PAGES, QUIZ_SCREEN_GC_MS, cardsKey, isPersistableQuizQuery, nextCardsPage, paperKey, reviewKey } from './keys';

const KEYS = [cardsKey('s'), paperKey('s', 'q', 'a'), reviewKey('s', 'q')];

describe('quiz queries', () => {
  it('are never written to the persisted cache: papers, answers and reviews stay in memory', () => {
    for (const key of KEYS) {
      expect(isPersistableQuizQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
    expect(isPersistableQuizQuery(['classes', 'mine'])).toBe(true);
  });

  it('drops the paper and the review as soon as their screen closes', () => {
    expect(QUIZ_SCREEN_GC_MS).toBe(0);
  });

  it('pages within a bound', () => {
    expect(nextCardsPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextCardsPage({ nextCursor: 'c' }, QUIZ_CARDS_MAX_PAGES)).toBeUndefined();
    expect(nextCardsPage({}, 1)).toBeUndefined();
  });
});
