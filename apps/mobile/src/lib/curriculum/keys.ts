/**
 * Query keys of curriculum progress: a child's levels (a teacher's decision about a child), the evidence behind them and the
 * objectives a teacher searches for. Everything under this root is memory-only.
 */

export const CURRICULUM_ROOT = 'curriculum';

export const capabilitiesKey = (schoolId: string) => [CURRICULUM_ROOT, 'capabilities', schoolId] as const;
export const masteryKey = (schoolId: string, studentId: string) => [CURRICULUM_ROOT, 'mastery', schoolId, studentId] as const;
export const evidenceKey = (schoolId: string, studentId: string) => [CURRICULUM_ROOT, 'evidence', schoolId, studentId] as const;
/** The one-row read that tells a guardian whether the school shows progress at all (the API has no flag a guardian may read). */
export const probeKey = (schoolId: string, studentId: string) => [CURRICULUM_ROOT, 'probe', schoolId, studentId] as const;
export const objectiveSearchKey = (schoolId: string, term: string) => [CURRICULUM_ROOT, 'objectives', schoolId, term] as const;

/**
 * Nothing of curriculum progress is written to TanStack's persisted cache (SQLite). It lives in memory only and is dropped at
 * sign-out; opened without a connection, the screens say that they need one instead of showing anything old.
 */
export function isPersistableCurriculumQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== CURRICULUM_ROOT;
}

/** How long an unused list stays in memory (the app default is a day). */
export const CURRICULUM_GC_MS = 3 * 60_000;

/** Rows per page, and pages kept per list (bounded memory on cheap phones). */
export const CURRICULUM_PAGE_SIZE = 20;
export const CURRICULUM_MAX_PAGES = 5;

/** The cursor of the next page, or `undefined` at the end or at the bound. */
export function nextCurriculumPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= CURRICULUM_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
