/**
 * ISO weeks for the release-gate screens (M14a, D44). The API's weeks are ISO weeks (Monday to Sunday) over the
 * school-local dates it stored, so the range is chosen in ISO week codes ("2026-W49") and sent as the Monday of the first
 * week and the Sunday of the last. Pure calendar arithmetic: no time zone, no browser clock (the day is an argument).
 */
import { addDays, daysBetween, isIsoDate } from "@/lib/attendance/dates";

/** The API allows at most this many weeks in one request (422 `analytics.range_too_large`). */
export const MAX_WEEKS = 26;
/** The API's default range, used when nothing is chosen. */
export const DEFAULT_WEEKS = 8;

const WEEK_CODE = /^(\d{4})-W(\d{2})$/;

/** The Monday of ISO week 1 of `year` (the week with 4 January). */
function firstMonday(year: number): string {
  const jan4 = `${String(year).padStart(4, "0")}-01-04`;
  const weekday = isoWeekday(jan4);
  return addDays(jan4, 1 - weekday);
}

/** 1 (Monday) to 7 (Sunday). */
function isoWeekday(date: string): number {
  const day = new Date(`${date}T00:00:00Z`).getUTCDay();
  return day === 0 ? 7 : day;
}

/** How many ISO weeks `year` has (52 or 53). */
export function weeksInYear(year: number): number {
  return daysBetween(firstMonday(year), firstMonday(year + 1)) / 7;
}

/** True for "2026-W49" naming a week that exists (W53 only in the years that have one). */
export function isWeekCode(value: string | null | undefined): value is string {
  const match = WEEK_CODE.exec(value ?? "");
  if (!match) return false;
  const year = Number(match[1]);
  const week = Number(match[2]);
  return year >= 1970 && year <= 9000 && week >= 1 && week <= weeksInYear(year);
}

/** The ISO week code of a calendar date ("2026-12-02" is "2026-W49"). */
export function weekOfDate(date: string): string {
  if (!isIsoDate(date)) return date;
  // The Thursday of the date's week decides which ISO year it belongs to.
  const thursday = addDays(date, 4 - isoWeekday(date));
  const year = Number(thursday.slice(0, 4));
  const week = daysBetween(firstMonday(year), addDays(thursday, -3)) / 7 + 1;
  return `${String(year).padStart(4, "0")}-W${String(week).padStart(2, "0")}`;
}

/** The Monday of a week ("2026-W49" is "2026-11-30"). */
export function weekStart(week: string): string {
  const match = WEEK_CODE.exec(week);
  if (!match) return week;
  return addDays(firstMonday(Number(match[1])), (Number(match[2]) - 1) * 7);
}

/** The Sunday of a week. */
export function weekEnd(week: string): string {
  return addDays(weekStart(week), 6);
}

/** The week `count` weeks after `week` (negative goes back, across years). */
export function addWeeks(week: string, count: number): string {
  return weekOfDate(addDays(weekStart(week), count * 7));
}

/** Whole weeks from `from` to `to`, both included (a week to itself is 1; a reversed range is 0 or less). */
export function weekSpan(from: string, to: string): number {
  return daysBetween(weekStart(from), weekStart(to)) / 7 + 1;
}

/** The last `count` weeks up to and including the week of `today`, newest first (the choices of the range pickers). */
export function recentWeeks(today: string, count: number): string[] {
  const current = weekOfDate(today);
  return Array.from({ length: count }, (_, i) => addWeeks(current, -i));
}

export type RangeProblem = "order" | "tooLong";

/** A range is fine when it runs forwards and covers at most `MAX_WEEKS` weeks. */
export function rangeProblem(from: string, to: string): RangeProblem | null {
  const span = weekSpan(from, to);
  if (span < 1) return "order";
  if (span > MAX_WEEKS) return "tooLong";
  return null;
}

/** The API's `from` and `to` for a week range: the Monday of the first week and the Sunday of the last. */
export function apiRange(from: string, to: string): { from: string; to: string } {
  return { from: weekStart(from), to: weekEnd(to) };
}

/** What the screens keep in the address: ISO week codes (and, on the console, a school id). Nothing else. */
export interface RangeFilters {
  /** First week; absent together with `to` means the API's default (the last eight weeks). */
  from?: string;
  to?: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export interface ReleaseGateFilters extends RangeFilters {
  schoolId?: string;
}

/**
 * Reads the filters from a query string. Anything malformed is dropped; a range needs both ends and must be valid, else
 * it is ignored as a whole (the API's default applies). `school` is a UUID.
 */
export function parseFilters(params: { get(name: string): string | null }): ReleaseGateFilters {
  const out: ReleaseGateFilters = {};
  const school = params.get("school")?.trim();
  if (school && UUID.test(school)) out.schoolId = school.toLowerCase();
  const from = params.get("from")?.trim().toUpperCase();
  const to = params.get("to")?.trim().toUpperCase();
  if (isWeekCode(from) && isWeekCode(to) && rangeProblem(from, to) === null) {
    out.from = from;
    out.to = to;
  }
  return out;
}

/** The query string for these filters (stable order, no empty values, no leading "?"). */
export function filtersToQuery(filters: ReleaseGateFilters): string {
  const params = new URLSearchParams();
  if (filters.schoolId) params.set("school", filters.schoolId);
  if (filters.from && filters.to) {
    params.set("from", filters.from);
    params.set("to", filters.to);
  }
  return params.toString();
}

/** The query the API takes for these filters (no `from`/`to` means its default range). */
export function apiQuery(filters: ReleaseGateFilters): { schoolId?: string; from?: string; to?: string } {
  const range = filters.from && filters.to ? apiRange(filters.from, filters.to) : {};
  return { ...(filters.schoolId ? { schoolId: filters.schoolId } : {}), ...range };
}
