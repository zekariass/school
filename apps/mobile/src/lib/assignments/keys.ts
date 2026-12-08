/**
 * Query keys of the assignments. Everything under this root is memory-only: assignment titles and instructions, what a child
 * wrote or photographed, and the teacher's feedback are children's own work.
 */

export const ASSIGNMENTS_ROOT = 'assignments';

export const classListKey = (schoolId: string, classId: string, status: string | null) => [ASSIGNMENTS_ROOT, 'class', schoolId, classId, status ?? 'all'] as const;
export const studentListKey = (schoolId: string, studentId: string) => [ASSIGNMENTS_ROOT, 'student', schoolId, studentId] as const;
/** One cheap read that tells whether the school has assignments on for this person (403 `assignments.feature_disabled` when not). */
export const probeKey = (schoolId: string, ownerId: string) => [ASSIGNMENTS_ROOT, 'probe', schoolId, ownerId] as const;
export const assignmentKey = (schoolId: string, assignmentId: string) => [ASSIGNMENTS_ROOT, 'one', schoolId, assignmentId] as const;
export const attemptsKey = (schoolId: string, assignmentId: string, studentId: string) => [ASSIGNMENTS_ROOT, 'attempts', schoolId, assignmentId, studentId] as const;
export const rosterKey = (schoolId: string, assignmentId: string) => [ASSIGNMENTS_ROOT, 'roster', schoolId, assignmentId] as const;

export const groupsKey = (schoolId: string, assignmentId: string) => [ASSIGNMENTS_ROOT, 'groups', schoolId, assignmentId] as const;
export const extensionsKey = (schoolId: string, assignmentId: string) => [ASSIGNMENTS_ROOT, 'extensions', schoolId, assignmentId] as const;

/**
 * Nothing of the assignments is written to TanStack's persisted cache (SQLite): the work, the feedback and the names describe
 * children's school life. It lives in memory only and is dropped at sign-out; opened without a connection, the screens say that
 * they need one instead of showing anything old.
 */
export function isPersistableAssignmentQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== ASSIGNMENTS_ROOT;
}

/** How long an unused page stays in memory (the app default is a day). */
export const ASSIGNMENTS_GC_MS = 3 * 60_000;

/** Rows per page, and pages kept per list (bounded memory on cheap phones). */
export const ASSIGNMENTS_PAGE_SIZE = 20;
export const ASSIGNMENTS_MAX_PAGES = 5;

/** The cursor of the next page, or `undefined` at the end or at the bound. */
export function nextAssignmentsPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= ASSIGNMENTS_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
