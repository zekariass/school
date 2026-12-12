/**
 * Notifications of group classes (TUTORING_GROUP_ENROLMENT_CONFIRMED, _NEW_ENROLMENT, _MIN_REACHED, _FULL, _BELOW_MINIMUM,
 * _SECTION_CANCELLED, _ENROLMENT_CANCELLED, _SESSION_REMINDER, _SESSION_REFUNDED, and M47d's _PLACE_REQUESTED|ACCEPTED|DECLINED|ENDED and _VENUE_CHANGED). The push has generic text (never a name, a time, a
 * price or a reason) and its `data.path` is the family's `/tutoring/group-enrolments/{id}` or the tutor's
 * `/tutoring/teaching/group-sections/{id}`. Pure: the path mapper (`lib/notifications/routes.ts`) uses this. The id is checked as a
 * UUID and nothing else is put in the route.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export const FAMILY_GROUP_PATH = new RegExp(`^/tutoring/group-enrolments/(${UUID})$`);
export const TUTOR_GROUP_PATH = new RegExp(`^/tutoring/teaching/group-sections/(${UUID})$`);
/** D67: a reviewer decided on one of the tutor's classes; the tutor's list of classes shows the result (the id is checked and not put in the route). */
export const TUTOR_CLASS_PATH = new RegExp(`^/tutoring/teaching/group-classes/(${UUID})$`);
/** M47d: the adult's place in a class at a home (`GroupNotices.placePath`). The tutor's notices of a home class use the weekly time's path above. */
export const FAMILY_PLACE_PATH = new RegExp(`^/tutoring/group-places/(${UUID})$`);

/** The screen a group-class path opens, or null (not one of ours). */
export function groupNotificationRoute(path: unknown): string | null {
  if (typeof path !== 'string') return null;
  const family = FAMILY_GROUP_PATH.exec(path)?.[1];
  if (family) return `/tutor-directory/group-enrolments/${family}`;
  const place = FAMILY_PLACE_PATH.exec(path)?.[1];
  if (place) return `/tutor-directory/group-places/${place}`;
  const tutor = TUTOR_GROUP_PATH.exec(path)?.[1];
  if (tutor) return `/tutor-services/group-sections/${tutor}`;
  return TUTOR_CLASS_PATH.test(path) ? '/tutor-services/group-classes' : null;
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
  // D67: a class is reviewed on its own (generic text; the path holds the class id only)
  'TUTORING_GROUP_CLASS_REVIEWED',
  // M47d: classes at a home (generic texts; the paths hold the place's or the weekly time's id only)
  'TUTORING_GROUP_PLACE_REQUESTED',
  'TUTORING_GROUP_PLACE_ACCEPTED',
  'TUTORING_GROUP_PLACE_DECLINED',
  'TUTORING_GROUP_PLACE_ENDED',
  'TUTORING_GROUP_VENUE_CHANGED',
] as const;
