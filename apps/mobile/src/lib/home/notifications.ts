/**
 * Notifications of home tutorials (TUTORING_HOME_REQUEST_RECEIVED, _ACCEPTED, _DECLINED, _PROPOSED, _CANCELLED, _EXPIRED and
 * TUTORING_HOME_ADDRESS_SHARED). The push has generic text (never a name, a time, a reason or the address) and its `data.path`
 * is the family's `/tutoring/home-requests/{id}` or the tutor's API path `/tutors/me/home-requests/{id}`. Pure: the path mapper
 * (`lib/notifications/routes.ts`) uses this. The id is checked as a UUID and nothing else is put in the route.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export const FAMILY_HOME_PATH = new RegExp(`^/tutoring/home-requests/(${UUID})$`);
export const TUTOR_HOME_PATH = new RegExp(`^/tutors/me/home-requests/(${UUID})$`);

/** The screen a home-request path opens, or null (not one of ours). */
export function homeRequestRoute(path: unknown): string | null {
  if (typeof path !== 'string') return null;
  const family = FAMILY_HOME_PATH.exec(path)?.[1];
  if (family) return `/tutor-directory/home-requests/${family}`;
  const tutor = TUTOR_HOME_PATH.exec(path)?.[1];
  return tutor ? `/tutor-services/home-requests/${tutor}` : null;
}

export const HOME_NOTIFICATION_TYPES = [
  'TUTORING_HOME_REQUEST_RECEIVED',
  'TUTORING_HOME_REQUEST_ACCEPTED',
  'TUTORING_HOME_REQUEST_DECLINED',
  'TUTORING_HOME_REQUEST_PROPOSED',
  'TUTORING_HOME_REQUEST_CANCELLED',
  'TUTORING_HOME_REQUEST_EXPIRED',
  'TUTORING_HOME_ADDRESS_SHARED',
] as const;
