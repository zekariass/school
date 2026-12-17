/**
 * Query keys of the lesson plans (M39, phone). Everything under this root is memory-only: a plan's title, sections and a
 * reviewer's comment are staff-only text about a teacher's work. Nothing is written to TanStack's persisted cache (SQLite) or
 * anywhere else on the phone; opened without a connection the screens say that they need one and show nothing old.
 */

export const LESSON_PLANS_ROOT = 'lesson-plans';

export const capabilitiesKey = (schoolId: string) => [LESSON_PLANS_ROOT, 'capabilities', schoolId] as const;
export const listKey = (schoolId: string, scope: string) => [LESSON_PLANS_ROOT, 'list', schoolId, scope] as const;
export const planKey = (schoolId: string, planId: string) => [LESSON_PLANS_ROOT, 'plan', schoolId, planId] as const;
/** What a new plan's form chooses from (classes the person teaches, subjects, periods of a year, formats of a level, parent plans). */
export const myClassesKey = (schoolId: string) => [LESSON_PLANS_ROOT, 'choices', schoolId, 'classes'] as const;
export const subjectsKey = (schoolId: string) => [LESSON_PLANS_ROOT, 'choices', schoolId, 'subjects'] as const;
export const periodsKey = (schoolId: string, yearId: string) => [LESSON_PLANS_ROOT, 'choices', schoolId, 'periods', yearId] as const;
export const templatesKey = (schoolId: string, level: string) => [LESSON_PLANS_ROOT, 'choices', schoolId, 'templates', level] as const;
export const parentsKey = (schoolId: string, level: string, classId: string, subjectId: string) =>
  [LESSON_PLANS_ROOT, 'choices', schoolId, 'parents', level, classId, subjectId] as const;

export function isPersistableLessonPlanQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== LESSON_PLANS_ROOT;
}

/** How long an unused plan stays in memory (the app default is a day). */
export const LESSON_PLANS_GC_MS = 3 * 60_000;
/** A list or a plan counts as fresh for this long. */
export const LESSON_PLANS_STALE_MS = 30_000;
export const CAPABILITIES_STALE_MS = 2 * 60_000;

/** Plans per page, and pages kept per list (bounded memory on cheap phones; older plans need a pull to refresh). */
export const LESSON_PLANS_PAGE_SIZE = 20;
export const LESSON_PLANS_MAX_PAGES = 5;

/** The cursor of the next page, or `undefined` at the end or at the bound. */
export function nextLessonPlanPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= LESSON_PLANS_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
