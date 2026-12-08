import { describe, expect, it } from 'vitest';

import { COLLECTION_LIMITS, collectionAudiences, createBody, draftOf, toggleItem, updateBody } from './collections';

describe('collections', () => {
  it('never offers an audience wider than the family or the school cap', () => {
    expect(collectionAudiences('SCHOOL')).toEqual(['STUDENT_TEACHER', 'GUARDIANS']);
    expect(collectionAudiences('STUDENT_TEACHER')).toEqual(['STUDENT_TEACHER']);
  });
  it('keeps the order of ticking and the limit', () => {
    expect(toggleItem(toggleItem(['a'], 'b'), 'a')).toEqual(['b']);
    const full = Array.from({ length: COLLECTION_LIMITS.items }, (_, n) => `${n}`);
    expect(toggleItem(full, 'x')).toEqual(full);
  });
  it('sends only what is filled in, and only what changed', () => {
    const empty = draftOf(null);
    expect(createBody({ ...empty, title: ' Art ' })).toEqual({ title: 'Art', collectionType: 'PROJECT', visibility: 'STUDENT_TEACHER', itemIds: [] });
    expect(updateBody(empty, empty)).toEqual({});
    expect(updateBody(empty, { ...empty, itemIds: ['a'] })).toEqual({ itemIds: ['a'] });
  });
});
