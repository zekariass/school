/**
 * Notifications of reviews (TUTORING_REVIEW_RECEIVED, TUTORING_REVIEW_REPLIED). The push has generic text (never the rating, the
 * words, a child's or a tutor's name) and its `data.path` carries nothing of the review:
 *
 * - a new review (to the tutor): `/tutoring/teaching/reviews` opens the tutor's Reviews screen;
 * - a reply (to the author): the family's `/tutoring/bookings/{id}` (a lesson) or `/tutoring/group-enrolments/{id}` (a class), which
 *   open the lesson or the enrolment screen, where the review and the reply are shown.
 *
 * Pure: the path mapper (`lib/notifications/routes.ts`) uses this. The id is checked as a UUID and nothing else (no query, fragment,
 * suffix or other host) is put in the route. The group-enrolment path is mapped by `lib/groups/notifications.ts`.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';

export const TUTOR_REVIEWS_PATH = '/tutoring/teaching/reviews';
export const FAMILY_LESSON_PATH = new RegExp(`^/tutoring/bookings/(${UUID})$`);

export const TUTOR_REVIEWS_ROUTE = '/tutor-services/reviews';

/** The screen a review notification opens, or null (not one of ours). */
export function reviewNotificationRoute(path: unknown): string | null {
  if (typeof path !== 'string') return null;
  if (path === TUTOR_REVIEWS_PATH) return TUTOR_REVIEWS_ROUTE;
  const lesson = FAMILY_LESSON_PATH.exec(path)?.[1];
  return lesson ? `/tutor-directory/lesson/${lesson}` : null;
}

export const REVIEW_NOTIFICATION_TYPES = ['TUTORING_REVIEW_RECEIVED', 'TUTORING_REVIEW_REPLIED'] as const;
