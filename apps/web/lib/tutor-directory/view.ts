/**
 * Pure rules of the directory screens. What may be shown is the API's answer (`capabilities`, a 403 or a 404): nothing
 * here guesses who a person is. Nothing names a country or a currency: both come from the API (D42).
 */
import { ApiRequestError } from "@/lib/api-error";
import { parseMoney } from "@/lib/fees/money";
import { isUuid } from "@/lib/feed/ids";
import type { AgeGroup, DeliveryMode, DirectoryCapabilities, LevelOption, OrderingFactor, RateUnit, SearchOrdering } from "./types";
import { ORDERING_FACTORS } from "./types";

export type DirectoryGate = "loading" | "hidden" | "not-verified" | "open" | "error";

/**
 * What the directory pages show. A 404 (a student's account: there is no directory for students) and a country where
 * the directory is off look like a page that does not exist; an adult the API does not accept is told so. A failed
 * refresh keeps the last answer (the API checks every read again); a 404 never does.
 */
export function directoryGate(capabilities: DirectoryCapabilities | undefined, error?: unknown): DirectoryGate {
  if (error instanceof ApiRequestError && error.status === 404) return "hidden";
  if (!capabilities) return error ? "error" : "loading";
  if (!capabilities.enabled) return "hidden";
  return capabilities.mayUse ? "open" : "not-verified";
}

/** Whether a link into the directory is offered anywhere: only when the API says it is on and this person may use it. */
export function showsDirectoryEntry(capabilities: DirectoryCapabilities | undefined): boolean {
  return capabilities?.enabled === true && capabilities.mayUse === true;
}

/** A name kept per language: the viewer's, else English, else the first one the API sent. */
export function localName(map: Readonly<Record<string, string>> | undefined, locale: string): string {
  if (!map) return "";
  return map[locale] ?? map.en ?? Object.values(map)[0] ?? "";
}

/** The levels of one curriculum version (a subject's), or all of them, in their order. */
export function levelsOf(levels: readonly LevelOption[] | undefined, versionId: string | undefined): LevelOption[] {
  return (levels ?? []).filter((level) => !versionId || level.versionId === versionId).sort((a, b) => (a.sequence ?? 0) - (b.sequence ?? 0));
}

/** The factors the API named, in its order, keeping only those this app has words for. */
export function knownFactors(ordering: SearchOrdering | undefined): OrderingFactor[] {
  return (ordering?.factors ?? []).filter((factor): factor is OrderingFactor => ORDERING_FACTORS.includes(factor));
}

/** "09:00:00" or "09:00" as "09:00". */
export function clockTime(value: string | undefined): string {
  return (value ?? "").slice(0, 5);
}

/** The name of an ISO day (1 = Monday) in the viewer's language. */
export function dayName(day: number, locale: string): string {
  // 1 January 2024 was a Monday.
  return new Intl.DateTimeFormat(locale, { weekday: "long", timeZone: "UTC" }).format(new Date(Date.UTC(2024, 0, day)));
}

// --- search filters ------------------------------------------------------------------------------------------------

export const QUERY_MIN = 2;
export const QUERY_MAX = 80;

/** The form as typed. An empty string means "any". */
export interface FilterDraft {
  q: string;
  subjectId: string;
  levelId: string;
  language: string;
  areaId: string;
  mode: DeliveryMode | "";
  ageGroup: AgeGroup | "";
  minRate: string;
  maxRate: string;
  rateUnit: RateUnit | "";
  day: string;
  acceptingOnly: boolean;
}

export const EMPTY_FILTERS: FilterDraft = {
  q: "",
  subjectId: "",
  levelId: "",
  language: "",
  areaId: "",
  mode: "",
  ageGroup: "",
  minRate: "",
  maxRate: "",
  rateUnit: "",
  day: "",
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

export interface FilterProblems {
  q?: "queryShort" | "queryLong";
  rate?: "rateInvalid" | "rateOrder";
}

export function filterProblems(draft: FilterDraft, currency: string | undefined): FilterProblems {
  const problems: FilterProblems = {};
  const length = [...draft.q.trim()].length;
  if (length > 0 && length < QUERY_MIN) problems.q = "queryShort";
  else if (length > QUERY_MAX) problems.q = "queryLong";
  if (currency) {
    const min = draft.minRate.trim() ? parseMoney(draft.minRate, currency) : undefined;
    const max = draft.maxRate.trim() ? parseMoney(draft.maxRate, currency) : undefined;
    if (min === null || max === null) problems.rate = "rateInvalid";
    else if (min !== undefined && max !== undefined && min > max) problems.rate = "rateOrder";
  }
  return problems;
}

/**
 * What is sent: only what was chosen. The currency (the visitor's country's, from the API) goes with a rate filter;
 * without a known currency the amounts are not sent, because their minor units would be unknown.
 */
export function toSearchParams(draft: FilterDraft, currency: string | undefined): SearchParams {
  const params: SearchParams = {};
  const q = draft.q.trim();
  if (q) params.q = q;
  if (isUuid(draft.subjectId)) params.subjectId = draft.subjectId;
  if (isUuid(draft.levelId)) params.levelId = draft.levelId;
  if (draft.language) params.language = draft.language;
  if (isUuid(draft.areaId)) params.areaId = draft.areaId;
  if (draft.mode) params.mode = draft.mode;
  if (draft.ageGroup) params.ageGroup = draft.ageGroup;
  if (currency) {
    const min = draft.minRate.trim() ? parseMoney(draft.minRate, currency) : null;
    const max = draft.maxRate.trim() ? parseMoney(draft.maxRate, currency) : null;
    if (min !== null) params.minRate = min;
    if (max !== null) params.maxRate = max;
  }
  if (draft.rateUnit) params.rateUnit = draft.rateUnit;
  if (currency && (params.minRate !== undefined || params.maxRate !== undefined || params.rateUnit)) params.currencyCode = currency;
  if (draft.day) params.day = Number(draft.day);
  if (draft.acceptingOnly) params.acceptingOnly = true;
  return params;
}
