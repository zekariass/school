import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';
import { TUTORING_ROOT, isPersistableTutoringQuery } from '@/lib/tutoring/keys';

import { bookingKey, bookingsKey, bookingsRoot, lessonKey, lessonsKey, lessonsRoot, noticeKey, walletEntriesKey, walletKey } from './keys';

const keys = [bookingsKey('UPCOMING', ''), bookingsKey('PAST', 'learner'), bookingKey('b'), noticeKey, lessonsKey('UPCOMING'), lessonKey('b'), walletKey, walletEntriesKey, bookingsRoot, lessonsRoot];

describe('the individual lessons queries', () => {
  it('all sit under the one memory-only root of the tutor marketplace', () => {
    for (const key of keys) expect(key[0]).toBe(TUTORING_ROOT);
  });

  it('are never written to the persisted cache (a child\'s first name, a tutor, a price, a tutor\'s earnings)', () => {
    for (const key of keys) {
      expect(isPersistableTutoringQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });
});
