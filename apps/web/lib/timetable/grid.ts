/**
 * The builder's grid: periods down, weekdays across, the lessons of one class (or one teacher, or one room) in the cells.
 * Pure: it arranges what `GET .../versions/{id}/entries` answered. Whether a placement is allowed is the API's decision
 * (`entries/check` and every write); nothing here guesses a clash.
 */
import type { BellPeriod, Entry, EntryRequest } from "./queries";

export type GridMode = "class" | "teacher" | "room";

export interface GridFilter {
  mode: GridMode;
  id: string;
}

export interface GridCell {
  /** 1 = Monday. */
  weekday: number;
  periodId: string;
  /** One lesson in the class view; a teacher or a room can hold several classes' lessons only through a clash-free timetable, so at most one in practice, but the shape allows a list. */
  entries: Entry[];
}

export interface GridRow {
  period: BellPeriod;
  /** Only LESSON periods take lessons; breaks, lunch and assembly are shown as bands. */
  lesson: boolean;
  cells: GridCell[];
}

/** The periods in the order of the day. */
export const sortedPeriods = (periods: readonly BellPeriod[]): BellPeriod[] =>
  [...periods].sort((a, b) => a.startsAt.localeCompare(b.startsAt) || a.periodNo - b.periodNo);

/** The lessons of one class, one teacher or one room; no filter keeps all. */
export function filterEntries(entries: readonly Entry[], filter: GridFilter | null): Entry[] {
  if (!filter || !filter.id) return [...entries];
  switch (filter.mode) {
    case "class":
      return entries.filter((e) => e.classId === filter.id);
    case "teacher":
      return entries.filter((e) => e.teachers.some((t) => t.teacherId === filter.id));
    case "room":
      return entries.filter((e) => e.roomId === filter.id);
  }
}

/** Monday to Friday, plus the weekend days that hold a lesson or that the person asked to see. */
export function gridWeekdays(entries: readonly Entry[], showWeekend: boolean): number[] {
  const days = new Set([1, 2, 3, 4, 5]);
  for (const entry of entries) if (entry.weekday >= 6) days.add(entry.weekday);
  if (showWeekend) {
    days.add(6);
    days.add(7);
  }
  return [...days].sort((a, b) => a - b);
}

/** One row per period, one cell per weekday. */
export function buildGrid(periods: readonly BellPeriod[], entries: readonly Entry[], weekdays: readonly number[]): GridRow[] {
  const byCell = new Map<string, Entry[]>();
  for (const entry of entries) {
    const key = `${entry.weekday}:${entry.periodId}`;
    const list = byCell.get(key) ?? [];
    list.push(entry);
    byCell.set(key, list);
  }
  return sortedPeriods(periods).map((period) => ({
    period,
    lesson: period.kind === "LESSON",
    cells: weekdays.map((weekday) => ({ weekday, periodId: period.id, entries: byCell.get(`${weekday}:${period.id}`) ?? [] })),
  }));
}

/** The request that places an existing lesson as it is (the body of a PUT that changes nothing). */
export function entryToRequest(entry: Entry): EntryRequest {
  return {
    classId: entry.classId,
    subjectId: entry.subjectId,
    weekday: entry.weekday,
    periodId: entry.periodId,
    ...(entry.roomId ? { roomId: entry.roomId } : {}),
    teachers: entry.teachers.map((t) => ({ teacherId: t.teacherId, role: t.role })),
  };
}

/** The same lesson in another weekday and period: the request of a move. */
export function movedRequest(entry: Entry, weekday: number, periodId: string): EntryRequest {
  return { ...entryToRequest(entry), weekday, periodId };
}

/** True when the lesson already sits in that cell (dropping it there changes nothing). */
export const isSameSlot = (entry: Pick<Entry, "weekday" | "periodId">, weekday: number, periodId: string): boolean =>
  entry.weekday === weekday && entry.periodId === periodId;

/** How many lessons the version holds per class: used to say which classes are still empty. */
export function lessonsPerClass(entries: readonly Entry[]): Map<string, number> {
  const counts = new Map<string, number>();
  for (const entry of entries) counts.set(entry.classId, (counts.get(entry.classId) ?? 0) + 1);
  return counts;
}
