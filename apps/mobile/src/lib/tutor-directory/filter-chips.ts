/**
 * The filters of the tutor search as the person sees them: one entry per thing set (a price range or a time window is one, however
 * many fields it fills), the section of the filter sheet each belongs to, and the patch that clears one. Pure, so the active-filter
 * chips under the search bar, the counts on the sheet's sections and the badge of the Filters button always agree.
 */
import type { FilterDraft } from './model';

export type FilterKey = 'subject' | 'level' | 'age' | 'delivery' | 'area' | 'media' | 'teaching' | 'duration' | 'price' | 'day' | 'time' | 'language' | 'accepting';

/** The collapsible sections of the filter sheet. */
export type FilterSectionId = 'curriculum' | 'lessons' | 'price' | 'when' | 'more';

export const FILTER_SECTION: Record<FilterKey, FilterSectionId> = {
  subject: 'curriculum',
  level: 'curriculum',
  delivery: 'lessons',
  area: 'lessons',
  media: 'lessons',
  teaching: 'lessons',
  duration: 'lessons',
  price: 'price',
  day: 'when',
  time: 'when',
  age: 'more',
  language: 'more',
  accepting: 'more',
};

const ORDER: readonly FilterKey[] = ['subject', 'level', 'delivery', 'area', 'media', 'teaching', 'duration', 'price', 'day', 'time', 'age', 'language', 'accepting'];

const isSet = (draft: FilterDraft, key: FilterKey, areaChosen: boolean): boolean => {
  switch (key) {
    case 'subject':
      return draft.subjectId !== '';
    case 'level':
      return draft.levelId !== '';
    case 'age':
      return draft.ageGroup !== '';
    case 'delivery':
      return draft.deliveryMode !== '';
    case 'area':
      return areaChosen && draft.deliveryMode === 'HOME';
    case 'media':
      return draft.mediaFormat !== '';
    case 'teaching':
      return draft.teachingType !== '';
    case 'duration':
      return draft.duration !== '';
    case 'price':
      return draft.minPrice.trim() !== '' || draft.maxPrice.trim() !== '';
    case 'day':
      return draft.day !== '';
    case 'time':
      return draft.timeFrom !== '' || draft.timeTo !== '';
    case 'language':
      return draft.language !== '';
    case 'accepting':
      return draft.acceptingOnly;
  }
};

/** The filters set, in the order of the sheet. The search words are not a filter. `areaChosen` is whether an area was picked (it counts for home lessons only). */
export function activeFilterKeys(draft: FilterDraft, areaChosen: boolean): FilterKey[] {
  return ORDER.filter((key) => isSet(draft, key, areaChosen));
}

/** How many filters of each section are set (a section with none is absent). */
export function sectionCounts(draft: FilterDraft, areaChosen: boolean): Partial<Record<FilterSectionId, number>> {
  const counts: Partial<Record<FilterSectionId, number>> = {};
  for (const key of activeFilterKeys(draft, areaChosen)) counts[FILTER_SECTION[key]] = (counts[FILTER_SECTION[key]] ?? 0) + 1;
  return counts;
}

/**
 * What to change in the draft to clear one filter. The area lives outside the draft (the caller clears it); clearing the subject
 * leaves the level, which is a filter of its own with its own chip.
 */
export function clearFilter(key: FilterKey): Partial<FilterDraft> {
  switch (key) {
    case 'subject':
      return { subjectId: '' };
    case 'level':
      return { levelId: '' };
    case 'age':
      return { ageGroup: '' };
    case 'delivery':
      return { deliveryMode: '' };
    case 'area':
      return {};
    case 'media':
      return { mediaFormat: '' };
    case 'teaching':
      return { teachingType: '' };
    case 'duration':
      return { duration: '' };
    case 'price':
      return { minPrice: '', maxPrice: '' };
    case 'day':
      return { day: '' };
    case 'time':
      return { timeFrom: '', timeTo: '' };
    case 'language':
      return { language: '' };
    case 'accepting':
      return { acceptingOnly: false };
  }
}
