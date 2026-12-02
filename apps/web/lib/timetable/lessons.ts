/**
 * Dated lessons as the API answers them (`TimetableWeek`): grouped by day for the week views. Nothing here decides who may
 * see a lesson or what a lesson is: it only arranges what the API sent. Times are the wall-clock times of the lesson's own
 * zone (`startsAt`/`endsAt` with `timeZone`), never converted to the browser's.
 */
import { addDays, isoWeekday } from "./week";
import type { Lesson } from "./queries";

export interface DayColumn {
  /** The school-local calendar date. */
  date: string;
  /** 1 = Monday. */
  weekday: number;
  lessons: Lesson[];
}

/** "08:00:00" and "08:00" are both "08:00". */
export function hhmm(time: string): string {
  return /^\d{2}:\d{2}/.test(time) ? time.slice(0, 5) : time;
}

/** "08:00–08:45", the lesson's own wall-clock times. */
export function timeLabel(lesson: Pick<Lesson, "startsAt" | "endsAt">): string {
  return `${hhmm(lesson.startsAt)}–${hhmm(lesson.endsAt)}`;
}

/** True when the lesson's zone is not the zone the page shows (then the screen names the zone next to the time). */
export function zoneDiffers(lessonZone: string, displayZone: string | null | undefined): boolean {
  return !!displayZone && lessonZone !== displayZone;
}

/**
 * The name of a period in the viewer's language: the label for the locale, else for its base language, else the first one the
 * school wrote, else null (the screen then says "Period N").
 */
export function periodLabel(labels: Readonly<Record<string, string>> | undefined, locale: string): string | null {
  if (!labels) return null;
  const base = locale.split("-")[0] ?? locale;
  const found = labels[locale] ?? labels[base] ?? Object.values(labels).find((v) => v.trim() !== "");
  return found?.trim() ? found.trim() : null;
}

/** Lessons of one day in the order a person reads them: by start time, then period, then class name. */
export function sortLessons(lessons: readonly Lesson[]): Lesson[] {
  return [...lessons].sort(
    (a, b) =>
      a.startsAt.localeCompare(b.startsAt) ||
      a.periodNo - b.periodNo ||
      (a.className ?? "").localeCompare(b.className ?? "") ||
      a.id.localeCompare(b.id),
  );
}

/**
 * The days of the window [from, to] with their lessons. Saturday and Sunday are left out while they hold no lesson, so a
 * school week of five days is five columns; a window that holds a weekend lesson shows the day.
 */
export function dayColumns(from: string, to: string, lessons: readonly Lesson[]): DayColumn[] {
  const byDate = new Map<string, Lesson[]>();
  for (const lesson of lessons) {
    const list = byDate.get(lesson.date) ?? [];
    list.push(lesson);
    byDate.set(lesson.date, list);
  }
  const days: DayColumn[] = [];
  // At most 42 days are ever asked for (the API's limit); the guard keeps a bad window from looping.
  for (let date = from, guard = 0; date <= to && guard < 60; date = addDays(date, 1), guard++) {
    const weekday = isoWeekday(date);
    const list = sortLessons(byDate.get(date) ?? []);
    if (weekday > 5 && list.length === 0) continue;
    days.push({ date, weekday, lessons: list });
  }
  return days;
}

export type LessonStatus = Lesson["status"];

/** True for a lesson that differs from the published timetable on its date. */
export const isChanged = (lesson: Pick<Lesson, "status">): boolean => lesson.status !== "SCHEDULED";

/** The teachers to show for a lesson: the substitute alone when one takes it, else the timetable's teachers (lead first). */
export function teacherNames(lesson: Pick<Lesson, "status" | "substituteName" | "teachers">): string[] {
  if (lesson.status === "SUBSTITUTED" && lesson.substituteName) return [lesson.substituteName];
  return [...lesson.teachers]
    .sort((a, b) => (a.role === b.role ? 0 : a.role === "LEAD" ? -1 : 1))
    .map((t) => t.displayName ?? "")
    .filter((name) => name !== "");
}

/** How many lessons of the list are changed (for the summary line of a week). */
export const changedCount = (lessons: readonly Pick<Lesson, "status">[]): number => lessons.filter(isChanged).length;

/** Lessons the caller can still change with an override: not in the past (the API decides again). */
export const canChangeOn = (date: string, today: string): boolean => date >= today;
