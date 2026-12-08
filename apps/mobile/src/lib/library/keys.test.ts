import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { capabilitiesKey, categoriesKey, collectionKey, collectionsKey, resourceKey, resourcesKey } from './keys';

describe('the library is never persisted', () => {
  it.each([capabilitiesKey('s'), resourcesKey('s', 'q', '', ''), resourceKey('s', 'r'), categoriesKey('s'), collectionsKey('s'), collectionKey('s', 'c')])('%j', (...key) => {
    expect(isPersistableQuery(key.flat())).toBe(false);
  });
});
