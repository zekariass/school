/**
 * Pure rules of the directory screens, the same as the web's `lib/tutor-directory/view.ts` (change both together). Who may see
 * the directory is the API's answer; nothing here names a country or a currency (D42).
 */
import { ApiRequestError } from '@/lib/api-error';

import type { AgeGroup, DeliveryMode, DirectoryCapabilities, OrderingFactor, RateUnit, SearchOrdering } from './types';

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

export const QUERY_MIN = 2;
export const QUERY_MAX = 80;

/** The form as typed. An empty string means "any". */
export interface FilterDraft {
  q: string;
  subjectId: string;
  levelId: string;
  language: string;
  mode: DeliveryMode | '';
  ageGroup: AgeGroup | '';
  minRate: string;
  maxRate: string;
  rateUnit: RateUnit | '';
  day: string;
  acceptingOnly: boolean;
}

export const EMPTY_FILTERS: FilterDraft = {
  q: '',
  subjectId: '',
  levelId: '',
  language: '',
  mode: '',
  ageGroup: '',
  minRate: '',
  maxRate: '',
  rateUnit: '',
  day: '',
  acceptingOnly: false,
};

/** The query of `GET /tutor-directory/search`, without paging. */
export interface SearchParams {
  q?: string;
  subjectId?: string;
  levelId?: string;
  language?: string;
  areaId?: string;
  mode?: DeliveryMode;
  ageGroup?: AgeGroup;
  minRate?: number;
  maxRate?: number;
  currencyCode?: string;
  rateUnit?: RateUnit;
  day?: number;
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
  rate?: 'rateInvalid' | 'rateOrder';
}

const amountOf = (text: string, currency: Currency) => (text.trim() ? parseAmount(text, currency.minorUnits) : undefined);

export function filterProblems(draft: FilterDraft, currency: Currency | undefined): FilterProblems {
  const problems: FilterProblems = {};
  const length = [...draft.q.trim()].length;
  if (length > 0 && length < QUERY_MIN) problems.q = 'queryShort';
  else if (length > QUERY_MAX) problems.q = 'queryLong';
  if (currency) {
    const min = amountOf(draft.minRate, currency);
    const max = amountOf(draft.maxRate, currency);
    if (min === null || max === null) problems.rate = 'rateInvalid';
    else if (min !== undefined && max !== undefined && min > max) problems.rate = 'rateOrder';
  }
  return problems;
}

/** Only what was chosen is sent. Without a known currency no amount and no rate unit's currency is sent. */
export function toSearchParams(draft: FilterDraft, areaId: string | undefined, currency: Currency | undefined): SearchParams {
  const params: SearchParams = {};
  const q = draft.q.trim();
  if (q) params.q = q;
  if (draft.subjectId) params.subjectId = draft.subjectId;
  if (draft.levelId) params.levelId = draft.levelId;
  if (draft.language) params.language = draft.language;
  if (areaId) params.areaId = areaId;
  if (draft.mode) params.mode = draft.mode;
  if (draft.ageGroup) params.ageGroup = draft.ageGroup;
  if (currency) {
    const min = amountOf(draft.minRate, currency);
    const max = amountOf(draft.maxRate, currency);
    if (typeof min === 'number') params.minRate = min;
    if (typeof max === 'number') params.maxRate = max;
  }
  if (draft.rateUnit) params.rateUnit = draft.rateUnit;
  if (currency && (params.minRate !== undefined || params.maxRate !== undefined || params.rateUnit)) params.currencyCode = currency.code;
  if (draft.day) params.day = Number(draft.day);
  if (draft.acceptingOnly) params.acceptingOnly = true;
  return params;
}
