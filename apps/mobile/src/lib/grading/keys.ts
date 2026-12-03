/**
 * Query keys of grading: marks, grades, comments, ranks and the names of a class are children's data, so everything under this
 * root is memory-only.
 */

export const GRADING_ROOT = 'grading';

export const capabilitiesKey = (schoolId: string) => [GRADING_ROOT, 'capabilities', schoolId] as const;
/** A student reads their own (`studentId` absent), a guardian names the child. */
export const resultsKey = (schoolId: string, studentId: string | undefined) => [GRADING_ROOT, 'results', schoolId, studentId ?? 'self'] as const;
export const periodGradesKey = (schoolId: string, studentId: string | undefined) => [GRADING_ROOT, 'periodGrades', schoolId, studentId ?? 'self'] as const;
export const periodResultsKey = (schoolId: string, studentId: string | undefined) => [GRADING_ROOT, 'periodResults', schoolId, studentId ?? 'self'] as const;

/** One cheap read that tells whether this person grades this class (403 or 404 when not, or when grading is off). */
export const classProbeKey = (schoolId: string, classId: string) => [GRADING_ROOT, 'probe', schoolId, classId] as const;
export const assessmentsKey = (schoolId: string, classId: string, status: string | null) => [GRADING_ROOT, 'assessments', schoolId, classId, status ?? 'all'] as const;
export const assessmentResultsKey = (schoolId: string, classId: string, assessmentId: string) => [GRADING_ROOT, 'marks', schoolId, classId, assessmentId] as const;
export const rubricKey = (schoolId: string, rubricId: string) => [GRADING_ROOT, 'rubric', schoolId, rubricId] as const;

/**
 * Nothing of grading is written to TanStack's persisted cache (SQLite). It lives in memory only and is dropped at sign-out;
 * opened without a connection, the screens say that they need one instead of showing anything old.
 */
export function isPersistableGradingQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== GRADING_ROOT;
}

/** How long an unused page stays in memory (the app default is a day). */
export const GRADING_GC_MS = 3 * 60_000;

/** Rows per page, and pages kept per list (bounded memory on cheap phones). */
export const GRADING_PAGE_SIZE = 20;
export const GRADING_MAX_PAGES = 5;

/** The cursor of the next page, or `undefined` at the end or at the bound. */
export function nextGradingPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= GRADING_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
