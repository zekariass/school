/**
 * Notifications of group classes (TUTORING_GROUP_ENROLMENT_CONFIRMED, _NEW_ENROLMENT, _MIN_REACHED, _FULL, _BELOW_MINIMUM,
 * _SECTION_CANCELLED, _ENROLMENT_CANCELLED, _SESSION_REMINDER, _SESSION_REFUNDED). The push has generic text (never a name, a time, a
 * price or a reason) and its `data.path` is the family's `/tutoring/group-enrolments/{id}` or the tutor's
 * `/tutoring/teaching/group-sections/{id}`. Pure: the path mapper (`lib/notifications/routes.ts`) uses this. The id is checked as a
 * UUID and nothing else is put in the route.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export const FAMILY_GROUP_PATH = new RegExp(`^/tutoring/group-enrolments/(${UUID})$`);
export const TUTOR_GROUP_PATH = new RegExp(`^/tutoring/teaching/group-sections/(${UUID})$`);

/** The screen a group-class path opens, or null (not one of ours). */
export function groupNotificationRoute(path: unknown): string | null {
  if (typeof path !== 'string') return null;
  const family = FAMILY_GROUP_PATH.exec(path)?.[1];
  if (family) return `/tutor-directory/group-enrolments/${family}`;
  const tutor = TUTOR_GROUP_PATH.exec(path)?.[1];
  return tutor ? `/tutor-services/group-sections/${tutor}` : null;
}

export const GROUP_NOTIFICATION_TYPES = [
  'TUTORING_GROUP_ENROLMENT_CONFIRMED',
  'TUTORING_GROUP_NEW_ENROLMENT',
  'TUTORING_GROUP_MIN_REACHED',
  'TUTORING_GROUP_FULL',
  'TUTORING_GROUP_BELOW_MINIMUM',
  'TUTORING_GROUP_SECTION_CANCELLED',
  'TUTORING_GROUP_ENROLMENT_CANCELLED',
  'TUTORING_GROUP_SESSION_REMINDER',
  'TUTORING_GROUP_SESSION_REFUNDED',
  'TUTORING_GROUP_SESSION_DISPUTED',
  'TUTORING_GROUP_DISPUTE_DECIDED',
] as const;
