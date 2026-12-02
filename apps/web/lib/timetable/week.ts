/**
 * Week windows of the timetable screens. Every date here is a school-local calendar date ("2026-12-02"): calendar
 * arithmetic with no time zone and no daylight-saving change. "Today" comes from the API's capabilities (`timeZone`) through
 * `localDateIn`, never from the browser's zone.
 */
import { addDays, isIsoDate, localDateIn } from "@/lib/attendance/dates";

export { addDays, isIsoDate, localDateIn };

/** ISO weekday of a calendar date: 1 = Monday ... 7 = Sunday. An invalid date answers 1. */
export function isoWeekday(date: string): number {
  if (!isIsoDate(date)) return 1;
  const day = new Date(`${date}T00:00:00Z`).getUTCDay();
  return day === 0 ? 7 : day;
}

/** The Monday of the week that holds `date`. */
export function mondayOf(date: string): string {
  return addDays(date, 1 - isoWeekday(date));
}

/** Monday to Sunday of the week that holds `anchor` (inclusive, the shape the API's windows take). */
export function weekWindow(anchor: string): { from: string; to: string } {
  const from = mondayOf(anchor);
  return { from, to: addDays(from, 6) };
}

/** The Monday `weeks` weeks after (negative: before) the week of `anchor`. */
export function shiftWeek(anchor: string, weeks: number): string {
  return addDays(mondayOf(anchor), weeks * 7);
}

/** The week to open: the date the caller named when it is a real date, else today in the school's zone. */
export function startDate(requested: string | null | undefined, timeZone: string, now: Date): string {
  return isIsoDate(requested) ? requested : localDateIn(timeZone, now);
}

/** A Monday, used only to name the weekdays (any known Monday would do). */
const REFERENCE_MONDAY = "2024-01-01";

/** The name of an ISO weekday (1 = Monday) in `locale`; the name does not depend on any calendar. */
export function weekdayName(weekday: number, locale: string, style: "long" | "short" = "long"): string {
  const date = new Date(`${addDays(REFERENCE_MONDAY, Math.min(7, Math.max(1, weekday)) - 1)}T12:00:00Z`);
  try {
    return new Intl.DateTimeFormat(locale, { weekday: style, timeZone: "UTC" }).format(date);
  } catch {
    return String(weekday);
  }
}
