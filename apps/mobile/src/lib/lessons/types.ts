import type { components } from '@school/api-client';

type S = components['schemas'];

export type Booking = S['TutoringBooking'];
export type BookingStatus = NonNullable<Booking['status']>;
export type BookingCapabilities = S['TutoringBookingCapabilities'];
export type BookingHeld = S['TutoringBookingHeld'];
export type BookingCreate = S['TutoringBookingCreateRequest'];
export type BookingPage = S['CursorPageTutoringBooking'];
export type RefundView = S['TutoringRefundView'];
export type CancelRequest = S['TutoringFamilyCancelRequest'];
export type TutorCancelRequest = S['TutoringTutorCancelRequest'];
export type DisputeRequest = S['TutoringDisputeRequest'];
export type JoinTicket = S['TutoringJoinTicket'];
export type FamilyNotice = S['TutoringFamilyNotice'];
export type Receipt = S['TutoringLessonReceipt'];

/** The tutor's side: a lesson as its tutor sees it (first name, age band and grade only). */
export type Lesson = S['TutoringLesson'];
export type LessonPage = S['CursorPageTutoringLesson'];
export type LessonLearner = S['TutoringLessonLearner'];
export type AgeBand = NonNullable<LessonLearner['ageBand']>;
export type TutorWallet = S['TutorWallet'];
export type WalletBalance = S['TutorWalletBalance'];
export type WalletEntry = S['TutorWalletEntry'];
export type WalletPage = S['CursorPageTutorWalletEntry'];

export type Scope = 'UPCOMING' | 'PAST';

/** The reason codes a family may give to cancel a paid lesson (the API refuses any other with 400). */
export const FAMILY_CANCEL_REASONS = ['SCHEDULE_CHANGE', 'NO_LONGER_NEEDED', 'LEARNER_UNWELL', 'TECHNICAL_PROBLEM', 'OTHER'] as const;
/** The reason codes a tutor may give to cancel a lesson. */
export const TUTOR_CANCEL_REASONS = ['TUTOR_UNAVAILABLE', 'TECHNICAL_PROBLEM', 'OTHER'] as const;
/** The reason codes of a dispute. */
export const DISPUTE_REASONS = ['TUTOR_ABSENT', 'LESSON_CUT_SHORT', 'TECHNICAL_PROBLEM', 'NOT_AS_DESCRIBED', 'CONDUCT', 'OTHER'] as const;

export type FamilyCancelReason = (typeof FAMILY_CANCEL_REASONS)[number];
export type TutorCancelReason = (typeof TUTOR_CANCEL_REASONS)[number];
export type DisputeReason = (typeof DISPUTE_REASONS)[number];

/**
 * Compile-time proof that each list is the whole enum of its request (M46b made the three cancel requests closed enums, one per
 * role): a new code of the API fails `typecheck` here until the screens have words for it.
 */
type Whole<Union extends string, List extends readonly string[]> = [Exclude<Union, List[number]>] extends [never] ? true : never;
export const _familyReasonsAreWhole: Whole<CancelRequest['reasonCode'], typeof FAMILY_CANCEL_REASONS> = true;
export const _tutorReasonsAreWhole: Whole<TutorCancelRequest['reasonCode'], typeof TUTOR_CANCEL_REASONS> = true;
export const _disputeReasonsAreWhole: Whole<DisputeRequest['reasonCode'], typeof DISPUTE_REASONS> = true;
