/** The lesson-planning settings a school may change, mapped to the id of their localized title and description. */
const LESSON_PLAN_SETTING_IDS = {
  "lesson_plans.notify_on_review": "notifyOnReview",
} as const;

export type LessonPlanSettingId = (typeof LESSON_PLAN_SETTING_IDS)[keyof typeof LESSON_PLAN_SETTING_IDS];

/** The localization id of a lesson-planning setting, or null for every other key. */
export function lessonPlanSettingId(key: string): LessonPlanSettingId | null {
  return Object.hasOwn(LESSON_PLAN_SETTING_IDS, key) ? (LESSON_PLAN_SETTING_IDS as Record<string, LessonPlanSettingId>)[key]! : null;
}

export const LESSON_PLANS_MODULE = "lesson_plans";

export const LESSON_PLAN_SETTING_KEYS: readonly string[] = Object.keys(LESSON_PLAN_SETTING_IDS);
