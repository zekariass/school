/** The assignment settings a school may change, mapped to the id of their localized title and description. */
const ASSIGNMENT_SETTING_IDS = {
  "assignments.group.max_size": "groupMaxSize",
  "assignments.translation.enabled": "translation",
} as const;

export type AssignmentSettingId = (typeof ASSIGNMENT_SETTING_IDS)[keyof typeof ASSIGNMENT_SETTING_IDS];

/** The localization id of an assignment setting, or null for every other key. */
export function assignmentSettingId(key: string): AssignmentSettingId | null {
  return Object.hasOwn(ASSIGNMENT_SETTING_IDS, key) ? (ASSIGNMENT_SETTING_IDS as Record<string, AssignmentSettingId>)[key]! : null;
}

export const ASSIGNMENTS_MODULE = "assignments";

export const ASSIGNMENT_SETTING_KEYS: readonly string[] = Object.keys(ASSIGNMENT_SETTING_IDS);
