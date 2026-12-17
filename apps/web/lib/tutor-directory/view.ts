/**
 * Pure rules of the directory screens. What may be shown is the API's answer (`capabilities`, a 403 or a 404): nothing
 * here guesses who a person is. Nothing names a country or a currency: both come from the API (D42).
 */
import { ApiRequestError } from "@/lib/api-error";
import { parseMoney } from "@/lib/fees/money";
import { isUuid } from "@/lib/feed/ids";
import type { DeliveryChoice, MediaFormat, TeachingType } from "@/lib/tutoring/types";
import type { AgeGroup, DirectoryCapabilities, LevelOption, OrderingFactor, SearchOrdering } from "./types";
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

/**
 * The level to keep when the subject changes: the chosen level stays when the new subject's curriculum version (or "any
 * subject", which offers every level) still offers it, else it is cleared. Choosing a subject never wipes a level that fits.
 */
export function levelAfterSubjectChange(levels: readonly LevelOption[] | undefined, levelId: string, versionId: string | undefined): string {
  if (!levelId) return "";
  return levelsOf(levels, versionId).some((level) => level.id === levelId) ? levelId : "";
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

/** The half-hour marks of a day, "00:00" to "23:30", for the time window. */
export const TIME_MARKS: readonly string[] = Array.from({ length: 48 }, (_, i) => `${String(Math.floor(i / 2)).padStart(2, "0")}:${i % 2 === 0 ? "00" : "30"}`);

/** The form as typed. An empty string means "any". */
export interface FilterDraft {
  q: string;
  subjectId: string;
  levelId: string;
  language: string;
  areaId: string;
  deliveryMode: DeliveryChoice | "";
  teachingType: TeachingType | "";
  mediaFormat: MediaFormat | "";
  duration: string;
  ageGroup: AgeGroup | "";
  minPrice: string;
  maxPrice: string;
  day: string;
  timeFrom: string;
  timeTo: string;
  acceptingOnly: boolean;
}

export const EMPTY_FILTERS: FilterDraft = {
  q: "",
  subjectId: "",
  levelId: "",
  language: "",
  areaId: "",
  deliveryMode: "",
  teachingType: "",
  mediaFormat: "",
  duration: "",
  ageGroup: "",
  minPrice: "",
  maxPrice: "",
  day: "",
  timeFrom: "",
  timeTo: "",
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

export interface FilterProblems {
  q?: "queryShort" | "queryLong";
  price?: "priceInvalid" | "priceOrder";
  time?: "timeBoth" | "timeOrder";
}

export function filterProblems(draft: FilterDraft, currency: string | undefined): FilterProblems {
  const problems: FilterProblems = {};
  const length = [...draft.q.trim()].length;
  if (length > 0 && length < QUERY_MIN) problems.q = "queryShort";
  else if (length > QUERY_MAX) problems.q = "queryLong";
  if (currency) {
    const min = draft.minPrice.trim() ? parseMoney(draft.minPrice, currency) : undefined;
    const max = draft.maxPrice.trim() ? parseMoney(draft.maxPrice, currency) : undefined;
    if (min === null || max === null) problems.price = "priceInvalid";
    else if (min !== undefined && max !== undefined && min > max) problems.price = "priceOrder";
  }
  // The API takes the two times together, as a window of the tutor's day.
  if ((draft.timeFrom === "") !== (draft.timeTo === "")) problems.time = "timeBoth";
  else if (draft.timeFrom && draft.timeTo <= draft.timeFrom) problems.time = "timeOrder";
  return problems;
}

/** Whether any filter other than the search words is set (the "clear" button and the count of active filters). */
export function activeFilterCount(draft: FilterDraft): number {
  return Object.entries(draft).filter(([key, value]) => key !== "q" && value !== "" && value !== false).length;
}

/**
 * What is sent: only what was chosen. The currency (the visitor's country's, from the API) goes with a price filter;
 * without a known currency the amounts are not sent, because their minor units would be unknown. The area counts only for
 * home lessons (the API looks it up in the places of the home services).
 */
export function toSearchParams(draft: FilterDraft, currency: string | undefined): SearchParams {
  const params: SearchParams = {};
  const q = draft.q.trim();
  if (q) params.q = q;
  if (isUuid(draft.subjectId)) params.subjectId = draft.subjectId;
  if (isUuid(draft.levelId)) params.levelId = draft.levelId;
  if (draft.language) params.language = draft.language;
  if (isUuid(draft.areaId) && draft.deliveryMode === "HOME") params.areaId = draft.areaId;
  if (draft.deliveryMode) params.deliveryMode = draft.deliveryMode;
  if (draft.teachingType) params.teachingType = draft.teachingType;
  if (draft.mediaFormat && draft.deliveryMode !== "HOME") params.mediaFormat = draft.mediaFormat;
  if (/^\d+$/.test(draft.duration)) params.duration = Number(draft.duration);
  if (draft.ageGroup) params.ageGroup = draft.ageGroup;
  if (currency) {
    const min = draft.minPrice.trim() ? parseMoney(draft.minPrice, currency) : null;
    const max = draft.maxPrice.trim() ? parseMoney(draft.maxPrice, currency) : null;
    if (min !== null) params.minPrice = min;
    if (max !== null) params.maxPrice = max;
    if (params.minPrice !== undefined || params.maxPrice !== undefined) params.currencyCode = currency;
  }
  if (draft.day) params.day = Number(draft.day);
  if (draft.timeFrom && draft.timeTo) {
    params.timeFrom = draft.timeFrom;
    params.timeTo = draft.timeTo;
  }
  if (draft.acceptingOnly) params.acceptingOnly = true;
  return params;
}
