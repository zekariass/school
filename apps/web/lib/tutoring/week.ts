/**
 * Pure date rules of the booking panel (M44w). A lesson is placed on a day **in the viewer's own zone** and shown in it,
 * with the zone named; the tutor's zone is only mentioned when it differs. The browser's zone is never read here: the
 * caller passes the person's place (D42). Days are Gregorian `YYYY-MM-DD` keys; the display calendar is not this
 * file's business.
 */

/** The longest window the slots endpoint answers, in days. */
export const SLOT_WINDOW_DAYS = 14;
/** The strip shows one week at a time (always inside the window the API allows). */
export const WEEK_DAYS = 7;

import { dayLabel, weekdayName } from "@/lib/calendar/format";
import { toDisplay, weekdayOf, type CalendarSystem } from "@/lib/calendar/dates";

const DAY = /^(\d{4})-(\d{2})-(\d{2})$/;

/** Milliseconds the zone is ahead of UTC at an instant (negative to the west). */
export function zoneOffsetMs(zone: string, at: number): number {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: zone,
    hourCycle: "h23",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  }).formatToParts(new Date(at));
  const get = (type: string) => Number(parts.find((part) => part.type === type)?.value ?? 0);
  return Date.UTC(get("year"), get("month") - 1, get("day"), get("hour"), get("minute"), get("second")) - Math.floor(at / 1000) * 1000;
}

/** The civil date of an instant in a zone. */
export function dayIn(instant: string | number | Date, zone: string): string {
  const date = new Date(instant);
  const parts = new Intl.DateTimeFormat("en-US", { timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(date);
  const get = (type: string) => parts.find((part) => part.type === type)?.value ?? "";
  return `${get("year")}-${get("month")}-${get("day")}`;
}

/** The instant a civil day starts in a zone (DST-safe: the offset is read at the result, not at the guess). */
export function startOfDayIn(day: string, zone: string): Date {
  const match = DAY.exec(day);
  if (!match) return new Date(Number.NaN);
  const guess = Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  const first = guess - zoneOffsetMs(zone, guess);
  return new Date(guess - zoneOffsetMs(zone, first));
}

/** A civil date moved by whole days. */
export function addDays(day: string, days: number): string {
  const match = DAY.exec(day);
  if (!match) return day;
  const date = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]) + days));
  return date.toISOString().slice(0, 10);
}

/** The days of the strip that starts at `start`. */
export function weekDays(start: string, count: number = WEEK_DAYS): string[] {
  return Array.from({ length: count }, (_, index) => addDays(start, index));
}

/** The ISO window `[from, to)` the slots call asks for: the strip's days, in the viewer's zone. */
export function weekWindow(start: string, zone: string, count: number = WEEK_DAYS): { from: string; to: string } {
  return { from: startOfDayIn(start, zone).toISOString(), to: startOfDayIn(addDays(start, count), zone).toISOString() };
}

export interface WeekLimits {
  /** Earlier weeks are offered only while the strip does not already start today. */
  canGoBack: boolean;
  /** Later weeks only while the service's booking horizon reaches into them. */
  canGoForward: boolean;
}

/** Whether the strip may move: never before today, never beyond the service's booking horizon (days from today). */
export function weekLimits(start: string, today: string, horizonDays: number | undefined): WeekLimits {
  const next = addDays(start, WEEK_DAYS);
  const lastDay = horizonDays === undefined ? undefined : addDays(today, horizonDays);
  return { canGoBack: start > today, canGoForward: lastDay === undefined ? true : next <= lastDay };
}

/** The start of the previous strip, not before today. */
export function previousStart(start: string, today: string): string {
  const back = addDays(start, -WEEK_DAYS);
  return back < today ? today : back;
}

export interface SlotLike {
  startsAt?: string | undefined;
  endsAt?: string | undefined;
}

/** The offered starts of each day in the viewer's zone, earliest first, as the API sent them (nothing is invented or filtered). */
export function groupByDay<T extends SlotLike>(slots: readonly T[] | undefined, zone: string): Map<string, T[]> {
  const days = new Map<string, T[]>();
  for (const slot of slots ?? []) {
    if (!slot.startsAt) continue;
    const day = dayIn(slot.startsAt, zone);
    days.set(day, [...(days.get(day) ?? []), slot]);
  }
  for (const list of days.values()) list.sort((a, b) => Date.parse(a.startsAt ?? "") - Date.parse(b.startsAt ?? ""));
  return days;
}

/** The first day of a strip that has a slot, or null. */
export function firstDayWithSlots(days: ReadonlyMap<string, unknown[]>, strip: readonly string[]): string | null {
  return strip.find((day) => (days.get(day)?.length ?? 0) > 0) ?? null;
}

/** "14:30" in the viewer's language and zone. */
export function formatClock(instant: string, zone: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { hour: "2-digit", minute: "2-digit", timeZone: zone }).format(new Date(instant));
}

/** "Thursday, December 10, 2026" or "Thursday, Tahsas 1, 2019 E.C.": a strip day in the person's display calendar and language. */
export function formatDayLong(day: string, locale: string, calendar: CalendarSystem = "gregorian"): string {
  return dayLabel(day, calendar, locale);
}

/** The short weekday of a strip day ("Thu") and its day number in the display calendar (Ethiopian days differ from Gregorian ones). */
export function dayParts(day: string, locale: string, calendar: CalendarSystem = "gregorian"): { weekday: string; number: string } {
  const weekday = weekdayName(weekdayOf(day), locale, "short");
  return { weekday, number: new Intl.NumberFormat(locale).format(toDisplay(day, calendar).day) };
}

/** "Africa/Nairobi (GMT+3)": the zone's name and its offset at an instant, so nobody has to guess what a time means. */
export function zoneLabel(zone: string, at: string | Date, locale: string): string {
  let offset = "";
  try {
    offset = new Intl.DateTimeFormat(locale, { timeZone: zone, timeZoneName: "shortOffset" }).formatToParts(new Date(at)).find((part) => part.type === "timeZoneName")?.value ?? "";
  } catch {
    offset = "";
  }
  return offset ? `${zone} (${offset})` : zone;
}

/**
 * The tutor's zone is mentioned only when its clock differs from the viewer's at the time shown (`at`): two zones with another
 * name but the same offset then, or the same zone, need no second sentence. Without `at` only the names are compared.
 */
export function showsTutorZone(viewerZone: string, tutorZone: string | undefined, at?: string | Date): boolean {
  if (!tutorZone || tutorZone === viewerZone) return false;
  if (at === undefined) return true;
  const moment = new Date(at).getTime();
  if (Number.isNaN(moment)) return true;
  try {
    return zoneOffsetMs(viewerZone, moment) !== zoneOffsetMs(tutorZone, moment);
  } catch {
    return true;
  }
}

/** The year and month of "now" on the civil calendar of a zone (the person's), else of the device when the zone is not known yet. */
export function civilMonthIn(now: number, zone: string | undefined): { year: number; month: number } {
  if (zone) {
    const [year, month] = dayIn(now, zone).split("-").map(Number);
    if (year && month) return { year, month };
  }
  const date = new Date(now);
  return { year: date.getFullYear(), month: date.getMonth() + 1 };
}
