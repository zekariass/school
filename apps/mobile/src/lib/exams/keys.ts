/**
 * Query keys of a student's exams. Only the list of exams lives here (titles, times, whether a code is needed: nothing of a
 * paper). The paper, the answers and the device key never go into a query: they stay in the exam screen's own state.
 * Everything under this root is memory-only.
 */

export const EXAMS_ROOT = 'exams';

export const examCardsKey = (schoolId: string) => [EXAMS_ROOT, 'cards', schoolId] as const;
/** One cheap read that tells whether this student has any exam in this school (403 when the feature is off). */
export const examProbeKey = (schoolId: string) => [EXAMS_ROOT, 'probe', schoolId] as const;

/** Nothing of the exams is written to TanStack's persisted cache (SQLite). */
export function isPersistableExamQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== EXAMS_ROOT;
}

/** How long an unused list stays in memory. */
export const EXAM_CARDS_GC_MS = 3 * 60_000;

export const EXAM_CARDS_PAGE_SIZE = 20;
export const EXAM_CARDS_MAX_PAGES = 5;

export function nextExamCardsPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= EXAM_CARDS_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
