/**
 * Lesson-plan notifications (`LESSON_PLAN_REVIEWED`). The push names no plan text, title, class or reviewer: its `data.path` is
 * `/lesson-plans/{planId}` and `data.schoolId` names the school. Pure: `lib/notifications/routes.ts` uses it. The plan itself is
 * checked by the API (404 for anybody who may not read it), so no id is trusted here and nothing about the plan goes into the route.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
const PLAN_PATH = new RegExp(`^/lesson-plans/(${UUID})$`);

/** The plan id of a notification path (without its query), or null when it is not a lesson-plan path. */
export const planIdFromPath = (pathWithoutQuery: string): string | null => PLAN_PATH.exec(pathWithoutQuery)?.[1] ?? null;

/**
 * The screen a lesson-plan path opens: `/lesson-plans/{id}` with the school when the push names it (so the screen need not look).
 * Only teachers and other staff have lesson plans: a guardian or a student lands on their own home. Null for a path that is not
 * one, and when the person has no role to open it in.
 */
export function lessonPlanRoute(pathWithoutQuery: string, homeRoute: string | null, schoolId: string | null): string | null | undefined {
  const planId = planIdFromPath(pathWithoutQuery);
  if (!planId) return undefined;
  if (!homeRoute) return null;
  if (!homeRoute.startsWith('/(teacher)/')) return homeRoute;
  return `/lesson-plans/${planId}${schoolId ? `?schoolId=${schoolId}` : ''}`;
}
