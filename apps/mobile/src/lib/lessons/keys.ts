import { TUTORING_ROOT } from '@/lib/tutoring/keys';

/**
 * Query keys of the individual-lessons screens (M46). They live under the memory-only `tutoring` root: a lesson names a child
 * (first name), a tutor and a price, so none of it is written to the phone (`isPersistableTutoringQuery`), and `clearTutoringMemory`
 * removes it at sign-out. A join ticket is never a query: it is a credential and lives in one component's state.
 */
export const bookingsKey = (scope: string, learnerId: string) => [TUTORING_ROOT, 'bookings', scope, learnerId] as const;
export const bookingKey = (bookingId: string) => [TUTORING_ROOT, 'booking', bookingId] as const;
export const bookingsRoot = [TUTORING_ROOT, 'bookings'] as const;
export const receiptKey = (bookingId: string) => [TUTORING_ROOT, 'receipt', bookingId] as const;
export const noticeKey = [TUTORING_ROOT, 'family-notice'] as const;
export const lessonsKey = (scope: string) => [TUTORING_ROOT, 'lessons', scope] as const;
export const lessonKey = (bookingId: string) => [TUTORING_ROOT, 'lesson', bookingId] as const;
export const lessonsRoot = [TUTORING_ROOT, 'lessons'] as const;
export const walletKey = [TUTORING_ROOT, 'wallet'] as const;
export const walletEntriesKey = [TUTORING_ROOT, 'wallet-entries'] as const;

/** A booking is read again while it is held (the countdown) and for a short time after paying (the lesson becomes confirmed). */
export const BOOKING_STALE_MS = 15_000;
