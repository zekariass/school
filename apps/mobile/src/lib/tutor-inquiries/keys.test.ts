import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import {
  INQUIRY_GC_MS,
  INQUIRY_MAX_PAGES,
  TUTOR_INQUIRIES_ROOT,
  blocksKey,
  capabilitiesKey,
  inquiryKey,
  isPersistableTutorInquiryQuery,
  listKey,
  messagesKey,
  nextInquiryPage,
} from './keys';

describe('tutor inquiry queries', () => {
  const keys = [capabilitiesKey, listKey, inquiryKey('i'), messagesKey('i'), blocksKey, [TUTOR_INQUIRIES_ROOT], [TUTOR_INQUIRIES_ROOT, 'anything', { with: 'object' }]];

  it('are never written to the persisted cache', () => {
    for (const key of keys) {
      expect(key[0]).toBe(TUTOR_INQUIRIES_ROOT);
      expect(isPersistableTutorInquiryQuery(key)).toBe(false);
    }
  });

  it('are wired into the one predicate the query provider really uses', () => {
    for (const key of keys) expect(isPersistableQuery(key)).toBe(false);
  });

  it('do not touch other queries', () => {
    expect(isPersistableTutorInquiryQuery(['classes', 'mine'])).toBe(true);
    expect(isPersistableQuery(['classes', 'mine'])).toBe(true);
    expect(isPersistableQuery(['tutorDirectory', 'search'])).toBe(false);
  });

  it('keep unused answers in memory for minutes, not a day', () => {
    expect(INQUIRY_GC_MS).toBeLessThanOrEqual(10 * 60_000);
  });

  it('page within a bound', () => {
    expect(nextInquiryPage({ nextCursor: 'c' }, 1)).toBe('c');
    expect(nextInquiryPage({ nextCursor: 'c' }, INQUIRY_MAX_PAGES)).toBeUndefined();
    expect(nextInquiryPage({}, 1)).toBeUndefined();
  });
});
