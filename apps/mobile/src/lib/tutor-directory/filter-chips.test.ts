import { describe, expect, it } from 'vitest';

import { FILTER_SECTION, activeFilterKeys, clearFilter, sectionCounts } from './filter-chips';
import { EMPTY_FILTERS, type FilterDraft } from './model';

const draft = (over: Partial<FilterDraft>): FilterDraft => ({ ...EMPTY_FILTERS, ...over });

describe('active filters', () => {
  it('has none for an empty draft, and the search words are not a filter', () => {
    expect(activeFilterKeys(EMPTY_FILTERS, false)).toEqual([]);
    expect(activeFilterKeys(draft({ q: 'maths' }), false)).toEqual([]);
  });

  it('lists what is set in the order of the sheet, a price range or a time window once', () => {
    const set = draft({ subjectId: 's', acceptingOnly: true, minPrice: '10', maxPrice: '20', timeFrom: '08:00', timeTo: '09:00', language: 'xx' });
    expect(activeFilterKeys(set, false)).toEqual(['subject', 'price', 'time', 'language', 'accepting']);
  });

  it('counts an area only for home lessons', () => {
    expect(activeFilterKeys(draft({ deliveryMode: 'ONLINE' }), true)).toEqual(['delivery']);
    expect(activeFilterKeys(draft({ deliveryMode: 'HOME' }), true)).toEqual(['delivery', 'area']);
    expect(activeFilterKeys(draft({ deliveryMode: 'HOME' }), false)).toEqual(['delivery']);
  });

  it('counts the filters of each section of the sheet', () => {
    const set = draft({ subjectId: 's', levelId: 'l', maxPrice: '5', day: '2', timeFrom: '08:00', timeTo: '09:00' });
    expect(sectionCounts(set, false)).toEqual({ curriculum: 2, price: 1, when: 2 });
    expect(sectionCounts(EMPTY_FILTERS, false)).toEqual({});
  });

  it('clears each filter and nothing else: clearing every one empties the draft', () => {
    const full = draft({
      subjectId: 's',
      levelId: 'l',
      language: 'xx',
      deliveryMode: 'HOME',
      teachingType: 'GROUP',
      mediaFormat: 'VIDEO',
      duration: '60',
      ageGroup: 'ADULT',
      minPrice: '1',
      maxPrice: '2',
      day: '3',
      timeFrom: '08:00',
      timeTo: '09:00',
      acceptingOnly: true,
    });
    const keys = activeFilterKeys(full, true);
    expect(keys).toHaveLength(Object.keys(FILTER_SECTION).length);
    const cleared = keys.reduce((current, key) => ({ ...current, ...clearFilter(key) }), full);
    expect(cleared).toEqual(EMPTY_FILTERS);
    expect(clearFilter('price')).toEqual({ minPrice: '', maxPrice: '' });
  });
});
