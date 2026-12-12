/**
 * Notifications of individual lessons and of the tutor's wallet (TUTORING_BOOKING_CONFIRMED, _LESSON_BOOKED, _PAYMENT_FAILED,
 * _LESSON_CANCELLED, _REFUND_RECORDED, _LESSON_REMINDER, _LESSON_RESCHEDULED, _EARNINGS_RELEASED, _GROUP_EARNING_REVERSED and TUTORING_PAYOUT_*). The push
 * has generic text and its `data.path` is the family's `/tutoring/bookings/{id}`, the tutor's `/tutoring/lessons/{id}`, or the tutor's
 * `/tutoring/wallet` (a payout adds `/payouts/{id}`). Pure: the path mapper (`lib/notifications/routes.ts`) uses this. An id is checked
 * as a UUID and **nothing from the path reaches the route** except the family's lesson id: the tutor's lesson and payout screens are
 * lists, not pages of one id.
 */

const UUID = '[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}';
export const FAMILY_LESSON_PATH = new RegExp(`^/tutoring/bookings/(${UUID})$`);
export const TUTOR_LESSON_PATH = new RegExp(`^/tutoring/lessons/${UUID}$`);
export const TUTOR_WALLET_PATH = new RegExp(`^/tutoring/wallet(?:/payouts/${UUID})?$`);

/** The screen a lesson or wallet path opens, or null (not one of ours). */
export function lessonNotificationRoute(path: unknown): string | null {
  if (typeof path !== 'string') return null;
  const family = FAMILY_LESSON_PATH.exec(path)?.[1];
  if (family) return `/tutor-directory/lesson/${family}`;
  if (TUTOR_LESSON_PATH.test(path)) return '/tutor-services/lessons';
  return TUTOR_WALLET_PATH.test(path) ? '/tutor-services/wallet' : null;
}

export const LESSON_NOTIFICATION_TYPES = [
  'TUTORING_BOOKING_CONFIRMED',
  'TUTORING_LESSON_BOOKED',
  'TUTORING_PAYMENT_FAILED',
  'TUTORING_LESSON_CANCELLED',
  'TUTORING_REFUND_RECORDED',
  'TUTORING_LESSON_REMINDER',
  'TUTORING_LESSON_RESCHEDULED',
  'TUTORING_EARNINGS_RELEASED',
  'TUTORING_GROUP_EARNING_REVERSED',
  'TUTORING_PAYOUT_ACCOUNT_VERIFIED',
  'TUTORING_PAYOUT_ACCOUNT_REJECTED',
  'TUTORING_PAYOUT_PAID',
  'TUTORING_PAYOUT_REJECTED',
  'TUTORING_PAYOUT_FAILED',
] as const;
