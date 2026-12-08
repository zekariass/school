/** The grading settings a school may change, mapped to the id of their localized title and description. */
const GRADING_SETTING_IDS = {
  "grading.absent_counts_as_zero": "absentCountsAsZero",
  "grading.notify_on_publish": "notifyOnPublish",
  "grading.marklist_approval_required": "marklistApprovalRequired",
  "grading.rank.visibility": "rankVisibility",
  "grading.rank.requires_all_subjects": "rankRequiresAllSubjects",
  "grading.rank.grade_enabled": "gradeRankEnabled",
  "grading.pass_percent": "passPercent",
  "quizzes.bank.review_required": "bankReviewRequired",
} as const;

export type GradingSettingId = (typeof GRADING_SETTING_IDS)[keyof typeof GRADING_SETTING_IDS];

/** The localization id of a grading setting, or null for every other key. */
export function gradingSettingId(key: string): GradingSettingId | null {
  return Object.hasOwn(GRADING_SETTING_IDS, key) ? (GRADING_SETTING_IDS as Record<string, GradingSettingId>)[key]! : null;
}

export const GRADING_MODULE = "grading";

export const GRADING_SETTING_ID_LIST: readonly GradingSettingId[] = Object.values(GRADING_SETTING_IDS);
