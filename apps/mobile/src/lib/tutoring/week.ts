/**
 * Pure date rules of the booking sheet (M44). A lesson is placed on a day **in the viewer's zone** and shown in it, with the zone
 * named; the tutor's zone is mentioned only when it differs. The zone is always passed in (the person's place, D42; the phone's
 * zone only before the place is known): nothing here reads the device. Days are Gregorian `YYYY-MM-DD` keys; the display calendar
 * only changes how a day is written (`useFormatCivilDate`). The same rules as the web's `lib/tutoring/week.ts`.
 */
import { addDays, type IsoDate } from '@/lib/calendar/civil';
import type { CalendarPreference } from '@/lib/calendar/format-instant';
import { dayInCalendar } from '@/lib/calendar/grid';
import { clockIn, dateIn, dayStart, offsetMinutes, usableZone, zonedParts } from '@/lib/calendar/zone';

import type { BookableSlot } from './types';

/** The longest window the slots endpoint answers, in days. */
export const SLOT_WINDOW_DAYS = 14;
/** The strip shows one week at a time (always inside the window the API allows). */
export const WEEK_DAYS = 7;

/** The civil date of an instant in a zone ("today" when the instant is now). */
export const dayIn = (instant: string | number | Date, zone: string): IsoDate => dateIn(new Date(instant).getTime(), zone);

/** The days of the strip that starts at `start`. */
export function weekDays(start: IsoDate, count: number = WEEK_DAYS): IsoDate[] {
  return Array.from({ length: count }, (_, index) => addDays(start, index));
}

/** The ISO window `[from, to)` the slots call asks for: the strip's days, in the viewer's zone. */
export function weekWindow(start: IsoDate, zone: string, count: number = WEEK_DAYS): { from: string; to: string } {
  return { from: new Date(dayStart(start, zone)).toISOString(), to: new Date(dayStart(addDays(start, count), zone)).toISOString() };
}

export interface WeekLimits {
  /** Earlier weeks are offered only while the strip does not already start today. */
  canGoBack: boolean;
  /** Later weeks only while the service's booking horizon reaches into them. */
  canGoForward: boolean;
}

/** Whether the strip may move: never before today, never beyond the service's booking horizon (days from today). */
export function weekLimits(start: IsoDate, today: IsoDate, horizonDays: number | undefined): WeekLimits {
  const next = addDays(start, WEEK_DAYS);
  const lastDay = horizonDays === undefined ? undefined : addDays(today, horizonDays);
  return { canGoBack: start > today, canGoForward: lastDay === undefined ? true : next <= lastDay };
}

/** The start of the previous strip, not before today. */
export function previousStart(start: IsoDate, today: IsoDate): IsoDate {
  const back = addDays(start, -WEEK_DAYS);
  return back < today ? today : back;
}

/** The offered starts of each day in the viewer's zone, earliest first, as the API sent them (nothing is invented or filtered). */
export function groupByDay(slots: readonly BookableSlot[] | undefined, zone: string): Map<IsoDate, BookableSlot[]> {
  const days = new Map<IsoDate, BookableSlot[]>();
  for (const slot of slots ?? []) {
    if (!slot.startsAt) continue;
    const day = dayIn(slot.startsAt, zone);
    days.set(day, [...(days.get(day) ?? []), slot]);
  }
  for (const list of days.values()) list.sort((a, b) => Date.parse(a.startsAt ?? '') - Date.parse(b.startsAt ?? ''));
  return days;
}

export type PartOfDay = 'MORNING' | 'AFTERNOON' | 'EVENING';

/** The parts of a day, in order, as the booking sheet lists them. */
export const PARTS_OF_DAY: readonly PartOfDay[] = ['MORNING', 'AFTERNOON', 'EVENING'];

/** Before 12:00 is morning, from 12:00 to 16:59 afternoon, from 17:00 evening: on the viewer's clock, for display only. */
export function partOfDay(startsAt: string, zone: string): PartOfDay {
  const minutes = zonedParts(Date.parse(startsAt), zone).minutes;
  return minutes < 12 * 60 ? 'MORNING' : minutes < 17 * 60 ? 'AFTERNOON' : 'EVENING';
}

/** A day's times (earliest first, as `groupByDay` gives them) under Morning / Afternoon / Evening; a part with no time is left out. */
export function groupByPartOfDay<T extends { startsAt?: string | undefined }>(slots: readonly T[], zone: string): { part: PartOfDay; slots: T[] }[] {
  return PARTS_OF_DAY.flatMap((part) => {
    const inPart = slots.filter((slot) => slot.startsAt && partOfDay(slot.startsAt, zone) === part);
    return inPart.length > 0 ? [{ part, slots: inPart }] : [];
  });
}

/** The first day of a strip that has a slot, or null. */
export function firstDayWithSlots(days: ReadonlyMap<IsoDate, unknown[]>, strip: readonly IsoDate[]): IsoDate | null {
  return strip.find((day) => (days.get(day)?.length ?? 0) > 0) ?? null;
}

/** The start of a slot in the viewer's zone and language ("2:30 PM", "14:30"). */
export const slotClock = (startsAt: string, zone: string, locale: string): string => clockIn(Date.parse(startsAt), zone, locale);

/**
 * The short weekday of a strip day ("Thu") and its day number in the person's display calendar (10 Dec 2026 is 1 in Tahsas in the
 * Ethiopian calendar). The weekday does not depend on the calendar; it is written at noon UTC so no zone can move it a day.
 */
export function dayParts(day: IsoDate, locale: string, calendar: CalendarPreference = 'gregorian'): { weekday: string; number: string } {
  const number = String(dayInCalendar(day, calendar).day);
  try {
    return { weekday: new Intl.DateTimeFormat(locale, { weekday: 'short', timeZone: 'UTC' }).format(new Date(`${day}T12:00:00Z`)), number };
  } catch {
    return { weekday: '', number };
  }
}

/** "GMT+3", "GMT-3:30", "GMT": the offset of a zone at an instant, written without `Intl`'s short-offset names (Hermes may lack them). */
export function offsetText(zone: string, atMs: number): string {
  const minutes = offsetMinutes(atMs, zone);
  if (minutes === 0) return 'GMT';
  const sign = minutes < 0 ? '-' : '+';
  const hours = Math.floor(Math.abs(minutes) / 60);
  const rest = Math.abs(minutes) % 60;
  return `GMT${sign}${hours}${rest ? `:${String(rest).padStart(2, '0')}` : ''}`;
}

/** "Africa/Nairobi (GMT+3)": the zone's name and its offset at an instant, so nobody has to guess what a time means. */
export function zoneNote(zone: string, atMs: number): string {
  const known = usableZone(zone);
  return `${known.replace(/_/g, ' ')} (${offsetText(known, atMs)})`;
}

/** The tutor's zone is mentioned only when its clock differs from the viewer's at that moment. */
export function showsTutorZone(viewerZone: string, tutorZone: string | undefined, atMs: number): boolean {
  if (!tutorZone || tutorZone === viewerZone) return false;
  return offsetMinutes(atMs, viewerZone) !== offsetMinutes(atMs, tutorZone);
}

/** The zone of the phone, only for the moment before the person's place is known; UTC when the runtime cannot say. */
export function deviceZone(): string {
  try {
    return usableZone(new Intl.DateTimeFormat().resolvedOptions().timeZone);
  } catch {
    return 'UTC';
  }
}
