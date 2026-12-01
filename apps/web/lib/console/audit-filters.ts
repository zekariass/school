/**
 * Filters of the platform audit-log viewer (S7.3). The URL carries ids, codes and instants only (no text: audit rows
 * hold none). Pure: the time zone is an argument, never the browser's.
 */
import { instantToLocal, localToInstant } from "@/lib/feed/schedule";

export interface AuditFilterValues {
  actorUserId?: string;
  actionPrefix?: string;
  targetType?: string;
  targetId?: string;
  schoolId?: string;
  /** ISO instant (UTC), start of the range. */
  from?: string;
  /** ISO instant (UTC), end of the range. */
  to?: string;
}

export type AuditFilterKey = keyof AuditFilterValues;

/** Quick filters for the action prefixes that matter most to platform staff. */
export const ACTION_CHIPS = ["safeguarding.", "moderation.", "user.", "support."] as const;

/** Query-string name of each filter. */
export const URL_PARAMS: Readonly<Record<AuditFilterKey, string>> = {
  actorUserId: "actor",
  actionPrefix: "action",
  targetType: "targetType",
  targetId: "target",
  schoolId: "school",
  from: "from",
  to: "to",
};

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** Action prefixes and target types are codes: letters, digits, dots, underscores and dashes. */
const CODE = /^[A-Za-z0-9_.-]{1,80}$/;
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?Z$/;

export function isUuid(value: string): boolean {
  return UUID.test(value);
}

export function isCode(value: string): boolean {
  return CODE.test(value);
}

/** An ISO UTC instant normalised to milliseconds, or null. */
export function normalizeInstant(value: string): string | null {
  if (!INSTANT.test(value)) return null;
  const time = Date.parse(value);
  return Number.isNaN(time) ? null : new Date(time).toISOString();
}

/** Reads filters from a query string. Anything malformed is dropped (the page never sends it on). */
export function parseAuditFilters(params: { get(name: string): string | null }): AuditFilterValues {
  const read = (key: AuditFilterKey) => params.get(URL_PARAMS[key])?.trim() || undefined;
  const out: AuditFilterValues = {};
  const actor = read("actorUserId");
  if (actor && isUuid(actor)) out.actorUserId = actor.toLowerCase();
  const action = read("actionPrefix");
  if (action && isCode(action)) out.actionPrefix = action;
  const targetType = read("targetType");
  if (targetType && isCode(targetType)) out.targetType = targetType;
  const target = read("targetId");
  if (target && isUuid(target)) out.targetId = target.toLowerCase();
  const school = read("schoolId");
  if (school && isUuid(school)) out.schoolId = school.toLowerCase();
  const from = read("from");
  const fromInstant = from ? normalizeInstant(from) : null;
  if (fromInstant) out.from = fromInstant;
  const to = read("to");
  const toInstant = to ? normalizeInstant(to) : null;
  if (toInstant) out.to = toInstant;
  return out;
}

const ORDER: readonly AuditFilterKey[] = ["actorUserId", "actionPrefix", "targetType", "targetId", "schoolId", "from", "to"];

/** The query string for these filters (stable order, no empty values, no leading "?"). */
export function auditFiltersToQuery(filters: AuditFilterValues): string {
  const params = new URLSearchParams();
  for (const key of ORDER) {
    const value = filters[key];
    if (value) params.set(URL_PARAMS[key], value);
  }
  return params.toString();
}

export function hasAuditFilters(filters: AuditFilterValues): boolean {
  return ORDER.some((key) => !!filters[key]);
}

/** The filters as the API's query parameters (the names are the filters' own); empty values are left out. */
export function auditApiQuery(filters: AuditFilterValues): AuditFilterValues {
  return Object.fromEntries(ORDER.flatMap((key) => (filters[key] ? [[key, filters[key]]] : []))) as AuditFilterValues;
}

/** Toggles an action prefix: the same prefix again clears it. */
export function toggleActionPrefix(filters: AuditFilterValues, prefix: string): AuditFilterValues {
  const { actionPrefix, ...rest } = filters;
  return actionPrefix === prefix ? rest : { ...rest, actionPrefix: prefix };
}

/** What the form holds: text fields as typed, times as the wall clock of the display zone (`datetime-local`). */
export interface AuditDraft {
  actorUserId: string;
  actionPrefix: string;
  targetType: string;
  targetId: string;
  schoolId: string;
  fromLocal: string;
  toLocal: string;
}

export const EMPTY_DRAFT: AuditDraft = {
  actorUserId: "",
  actionPrefix: "",
  targetType: "",
  targetId: "",
  schoolId: "",
  fromLocal: "",
  toLocal: "",
};

export type AuditProblem = "uuid" | "code" | "time" | "range";
export type AuditProblems = Partial<Record<keyof AuditDraft, AuditProblem>>;

export function draftFromFilters(filters: AuditFilterValues, timeZone: string): AuditDraft {
  return {
    actorUserId: filters.actorUserId ?? "",
    actionPrefix: filters.actionPrefix ?? "",
    targetType: filters.targetType ?? "",
    targetId: filters.targetId ?? "",
    schoolId: filters.schoolId ?? "",
    fromLocal: filters.from ? (instantToLocal(filters.from, timeZone) ?? "") : "",
    toLocal: filters.to ? (instantToLocal(filters.to, timeZone) ?? "") : "",
  };
}

export type DraftResult = { ok: true; filters: AuditFilterValues } | { ok: false; problems: AuditProblems };

/** Validates the form and turns it into filters; the picked times are read on the clock of `timeZone`. */
export function filtersFromDraft(draft: AuditDraft, timeZone: string): DraftResult {
  const problems: AuditProblems = {};
  const filters: AuditFilterValues = {};

  const uuid = (field: "actorUserId" | "targetId" | "schoolId") => {
    const value = draft[field].trim();
    if (!value) return;
    if (isUuid(value)) filters[field] = value.toLowerCase();
    else problems[field] = "uuid";
  };
  uuid("actorUserId");
  uuid("targetId");
  uuid("schoolId");

  const code = (field: "actionPrefix" | "targetType") => {
    const value = draft[field].trim();
    if (!value) return;
    if (isCode(value)) filters[field] = value;
    else problems[field] = "code";
  };
  code("actionPrefix");
  code("targetType");

  const time = (field: "fromLocal" | "toLocal", target: "from" | "to") => {
    const value = draft[field];
    if (!value) return;
    const instant = localToInstant(value, timeZone);
    if (instant) filters[target] = instant.toISOString();
    else problems[field] = "time";
  };
  time("fromLocal", "from");
  time("toLocal", "to");

  if (filters.from && filters.to && filters.from > filters.to) problems.toLocal = "range";

  return Object.keys(problems).length ? { ok: false, problems } : { ok: true, filters };
}
