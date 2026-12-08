/**
 * Query keys of the student's quizzes. A paper, a child's answers and a released review are children's data (a review also
 * carries an answer key): everything under this root is memory-only.
 */

export const QUIZZES_ROOT = 'quizzes';

/** `studentId` is a guardian's child; without it the cards are the signed-in student's own. */
export const cardsKey = (schoolId: string, studentId?: string) => [QUIZZES_ROOT, 'cards', schoolId, studentId ?? 'own'] as const;
export const paperKey = (schoolId: string, quizId: string, attemptId: string) => [QUIZZES_ROOT, 'paper', schoolId, quizId, attemptId] as const;
export const reviewKey = (schoolId: string, quizId: string, studentId?: string) => [QUIZZES_ROOT, 'review', schoolId, quizId, studentId ?? 'own'] as const;

/** Nothing of the quizzes is written to TanStack's persisted cache (SQLite). */
export function isPersistableQuizQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== QUIZZES_ROOT;
}

/** How long an unused list stays in memory. The paper and the review are dropped as soon as their screen closes (0). */
export const QUIZ_CARDS_GC_MS = 3 * 60_000;
export const QUIZ_SCREEN_GC_MS = 0;

export const QUIZ_CARDS_PAGE_SIZE = 20;
export const QUIZ_CARDS_MAX_PAGES = 5;

export function nextCardsPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= QUIZ_CARDS_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
