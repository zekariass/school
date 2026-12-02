/**
 * Query keys of the timetable views (M37a-mobile). Everything under this root is memory-only: a lesson names a class, a subject,
 * a teacher and a room, and a guardian's week is one child's school day. Nothing is written to TanStack's persisted cache
 * (SQLite) or anywhere else on the phone; opened without a connection the screens say so instead of showing an old week.
 */

export const TIMETABLE_ROOT = 'timetable';

export const capabilitiesKey = (schoolId: string) => [TIMETABLE_ROOT, 'capabilities', schoolId] as const;
export const myWeekKey = (schoolId: string, studentId: string | null, from: string) =>
  [TIMETABLE_ROOT, 'my', schoolId, studentId ?? 'self', from] as const;
export const classWeekKey = (schoolId: string, classId: string, from: string) => [TIMETABLE_ROOT, 'class', schoolId, classId, from] as const;

export function isPersistableTimetableQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== TIMETABLE_ROOT;
}

/** How long an unused week stays in memory (the app default is a day). */
export const TIMETABLE_GC_MS = 3 * 60_000;
/** A fetched week counts as fresh for this long (a substitution should show up soon). */
export const TIMETABLE_STALE_MS = 60_000;
/** The capabilities (a school switches the timetable on rarely). */
export const CAPABILITIES_STALE_MS = 2 * 60_000;
