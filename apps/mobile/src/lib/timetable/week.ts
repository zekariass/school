import { addDays, localDateIn } from '@/lib/attendance/dates';
import { isCivilDate } from '@/lib/sync/operations';

/**
 * Week windows of the timetable screens. Every date is a school-local calendar date ("2026-12-02"): plain calendar
 * arithmetic with no zone and no daylight-saving change. "Today" is read in the zone of the capabilities (the school's), never
 * the phone's.
 */

export { addDays, isCivilDate, localDateIn };

/** ISO weekday of a calendar date: 1 = Monday ... 7 = Sunday (1 for something that is not a date). */
export function isoWeekday(date: string): number {
  if (!isCivilDate(date)) return 1;
  const day = new Date(`${date}T00:00:00Z`).getUTCDay();
  return day === 0 ? 7 : day;
}

/** The Monday of the week that holds `date`. */
export function mondayOf(date: string): string {
  return addDays(date, 1 - isoWeekday(date));
}

/** Monday to Sunday of the week that holds `anchor` (inclusive: the shape of the API's windows). */
export function weekWindow(anchor: string): { from: string; to: string } {
  const from = mondayOf(anchor);
  return { from, to: addDays(from, 6) };
}

/** `anchor` moved by whole weeks (negative: earlier), as the Monday of that week. */
export function shiftWeek(anchor: string, weeks: number): string {
  return addDays(mondayOf(anchor), weeks * 7);
}

/** The date a screen opens on: the one it was asked for when that is a real date, else today in the school's zone. */
export function startDate(requested: string | null | undefined, timeZone: string, nowMs: number): string {
  return typeof requested === 'string' && isCivilDate(requested) ? requested : localDateIn(timeZone, nowMs);
}

/** Whether `anchor` falls in the same week as `today` (the "This week" shortcut is then not needed). */
export const isSameWeek = (anchor: string, today: string): boolean => mondayOf(anchor) === mondayOf(today);
