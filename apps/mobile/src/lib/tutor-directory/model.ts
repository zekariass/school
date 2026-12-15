/**
 * Pure rules of the directory screens, the same as the web's `lib/tutor-directory/view.ts` (change both together). Who may see
 * the directory is the API's answer; nothing here names a country or a currency (D42).
 */
import { ApiRequestError } from '@/lib/api-error';

import type { AgeGroup, DeliveryChoice, DirectoryCapabilities, MediaFormat, OrderingFactor, SearchOrdering, TeachingType } from './types';

export type DirectoryGate = 'loading' | 'hidden' | 'not-verified' | 'open' | 'error';

/** A 404 or a country where it is off looks like nothing; a 404 wins over an answer still in memory. */
export function directoryGate(capabilities: DirectoryCapabilities | undefined, error?: unknown): DirectoryGate {
  if (isGone(error)) return 'hidden';
  if (error instanceof ApiRequestError && error.problem?.code === 'tutor.directory_disabled') return 'hidden';
  if (!capabilities) return error ? 'error' : 'loading';
  if (!capabilities.enabled) return 'hidden';
  return capabilities.mayUse ? 'open' : 'not-verified';
}

export const isGone = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 404;

/** A way into the directory is offered only when the API says it is on and this person may use it. */
export function showsDirectoryEntry(capabilities: DirectoryCapabilities | undefined): boolean {
  return capabilities?.enabled === true && capabilities.mayUse === true;
}

export function localName(map: Readonly<Record<string, string>> | undefined, locale: string): string {
  if (!map) return '';
  return map[locale] ?? map.en ?? Object.values(map)[0] ?? '';
}

const FACTORS: readonly OrderingFactor[] = ['RELEVANCE', 'RECENT_ACTIVITY', 'DAILY_ROTATION'];

export function knownFactors(ordering: SearchOrdering | undefined): OrderingFactor[] {
  return (ordering?.factors ?? []).filter((factor): factor is OrderingFactor => FACTORS.includes(factor));
}

export const clockTime = (value: string | undefined): string => (value ?? '').slice(0, 5);

/** The name of an ISO day (1 = Monday). 1 January 2024 was a Monday. */
export function dayName(day: number, locale: string): string {
  return new Intl.DateTimeFormat(locale, { weekday: 'long', timeZone: 'UTC' }).format(new Date(Date.UTC(2024, 0, day)));
}

/** The short name of an ISO day (1 = Monday). */
export function dayShort(day: number, locale: string): string {
  return new Intl.DateTimeFormat(locale, { weekday: 'short', timeZone: 'UTC' }).format(new Date(Date.UTC(2024, 0, day)));
}

export const QUERY_MIN = 2;
export const QUERY_MAX = 80;

/**
 * The lesson lengths offered as a filter: the platform's list (`tutoring.durations`) from the capabilities, positive whole minutes,
 * shortest first. An empty list means the filter is not offered.
 */
export function lessonLengths(capabilities: DirectoryCapabilities | undefined): number[] {
  return [...new Set((capabilities?.lessonDurations ?? []).filter((minutes) => Number.isInteger(minutes) && minutes > 0))].sort((a, b) => a - b);
}

/** The half-hour marks of a day, "00:00" to "23:30", for the time window. */
export const TIME_MARKS: readonly string[] = Array.from({ length: 48 }, (_, i) => `${String(Math.floor(i / 2)).padStart(2, '0')}:${i % 2 === 0 ? '00' : '30'}`);

/** The form as typed. An empty string means "any". The area is chosen level by level beside it (`areaId` of `toSearchParams`). */
export interface FilterDraft {
  q: string;
  subjectId: string;
  levelId: string;
  language: string;
  deliveryMode: DeliveryChoice | '';
  teachingType: TeachingType | '';
  mediaFormat: MediaFormat | '';
  duration: string;
  ageGroup: AgeGroup | '';
  minPrice: string;
  maxPrice: string;
  day: string;
  timeFrom: string;
  timeTo: string;
  acceptingOnly: boolean;
}

export const EMPTY_FILTERS: FilterDraft = {
  q: '',
  subjectId: '',
  levelId: '',
  language: '',
  deliveryMode: '',
  teachingType: '',
  mediaFormat: '',
  duration: '',
  ageGroup: '',
  minPrice: '',
  maxPrice: '',
  day: '',
  timeFrom: '',
  timeTo: '',
  acceptingOnly: false,
};

/** The query of `GET /tutor-directory/search`, without paging. */
export interface SearchParams {
  q?: string;
  subjectId?: string;
  levelId?: string;
  language?: string;
  areaId?: string;
  deliveryMode?: DeliveryChoice;
  teachingType?: TeachingType;
  mediaFormat?: MediaFormat;
  duration?: number;
  ageGroup?: AgeGroup;
  minPrice?: number;
  maxPrice?: number;
  currencyCode?: string;
  day?: number;
  timeFrom?: string;
  timeTo?: string;
  acceptingOnly?: boolean;
}

/** The currency of the directory's country, from the reference data. */
export interface Currency {
  code: string;
  minorUnits: number;
}

/** A typed amount in minor units, or null when it is not an amount of that currency. */
export function parseAmount(text: string, minorUnits: number): number | null {
  const match = /^(\d{1,9})(?:\.(\d+))?$/.exec(text.trim());
  if (!match) return null;
  const fraction = match[2] ?? '';
  if (fraction.length > minorUnits) return null;
  return Number(match[1]! + fraction.padEnd(minorUnits, '0'));
}

export interface FilterProblems {
  q?: 'queryShort' | 'queryLong';
  price?: 'priceInvalid' | 'priceOrder';
  time?: 'timeBoth' | 'timeOrder';
}

const amountOf = (text: string, currency: Currency) => (text.trim() ? parseAmount(text, currency.minorUnits) : undefined);

export function filterProblems(draft: FilterDraft, currency: Currency | undefined): FilterProblems {
  const problems: FilterProblems = {};
  const length = [...draft.q.trim()].length;
  if (length > 0 && length < QUERY_MIN) problems.q = 'queryShort';
  else if (length > QUERY_MAX) problems.q = 'queryLong';
  if (currency) {
    const min = amountOf(draft.minPrice, currency);
    const max = amountOf(draft.maxPrice, currency);
    if (min === null || max === null) problems.price = 'priceInvalid';
    else if (min !== undefined && max !== undefined && min > max) problems.price = 'priceOrder';
  }
  // The API takes the two times together, as a window of the tutor's day.
  if ((draft.timeFrom === '') !== (draft.timeTo === '')) problems.time = 'timeBoth';
  else if (draft.timeFrom && draft.timeTo <= draft.timeFrom) problems.time = 'timeOrder';
  return problems;
}

/** How many filters other than the search words are set (the badge of the filter button). */
export function activeFilterCount(draft: FilterDraft, areaChosen: boolean): number {
  const set = Object.entries(draft).filter(([key, value]) => key !== 'q' && value !== '' && value !== false).length;
  return set + (areaChosen ? 1 : 0);
}

/**
 * Only what was chosen is sent. Without a known currency no amount is sent (its minor units would be unknown). The area counts
 * only for home lessons (the API looks it up in the places of the home services); a classroom format only for online ones.
 */
export function toSearchParams(draft: FilterDraft, areaId: string | undefined, currency: Currency | undefined): SearchParams {
  const params: SearchParams = {};
  const q = draft.q.trim();
  if (q) params.q = q;
  if (draft.subjectId) params.subjectId = draft.subjectId;
  if (draft.levelId) params.levelId = draft.levelId;
  if (draft.language) params.language = draft.language;
  if (areaId && draft.deliveryMode === 'HOME') params.areaId = areaId;
  if (draft.deliveryMode) params.deliveryMode = draft.deliveryMode;
  if (draft.teachingType) params.teachingType = draft.teachingType;
  if (draft.mediaFormat && draft.deliveryMode !== 'HOME') params.mediaFormat = draft.mediaFormat;
  if (/^\d+$/.test(draft.duration)) params.duration = Number(draft.duration);
  if (draft.ageGroup) params.ageGroup = draft.ageGroup;
  if (currency) {
    const min = amountOf(draft.minPrice, currency);
    const max = amountOf(draft.maxPrice, currency);
    if (typeof min === 'number') params.minPrice = min;
    if (typeof max === 'number') params.maxPrice = max;
    if (params.minPrice !== undefined || params.maxPrice !== undefined) params.currencyCode = currency.code;
  }
  if (draft.day) params.day = Number(draft.day);
  if (draft.timeFrom && draft.timeTo) {
    params.timeFrom = draft.timeFrom;
    params.timeTo = draft.timeTo;
  }
  if (draft.acceptingOnly) params.acceptingOnly = true;
  return params;
}

/**
 * The level to keep when the subject changes: the chosen level stays when the new subject's curriculum version (or "any
 * subject", which offers every level) still offers it, else it is cleared. Choosing a subject never wipes a level that fits.
 */
export function levelAfterSubjectChange(levels: readonly { id?: string; versionId?: string }[] | undefined, levelId: string, versionId: string | undefined): string {
  if (!levelId) return '';
  return (levels ?? []).some((level) => level.id === levelId && (!versionId || level.versionId === versionId)) ? levelId : '';
}
