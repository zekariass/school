import type { components } from "@school/api-client";

type S = components["schemas"];

// --- the family's side -------------------------------------------------------------------------------------------------
export type Booking = S["TutoringBooking"];
export type BookingStatus = NonNullable<Booking["status"]>;
export type BookingPage = S["CursorPageTutoringBooking"];
export type BookingHeld = S["TutoringBookingHeld"];
export type BookingCreate = S["TutoringBookingCreateRequest"];
export type BookingCapabilities = S["TutoringBookingCapabilities"];
export type FamilyCancelReason = S["TutoringFamilyCancelRequest"]["reasonCode"];
export type TutorCancelReason = S["TutoringTutorCancelRequest"]["reasonCode"];
export type PlatformCancelReason = S["TutoringPlatformCancelRequest"]["reasonCode"];
export type PlatformRefundReason = S["TutoringPlatformRefundRequest"]["reasonCode"];
export type DisputeDecisionReason = S["TutoringDisputeDecisionRequest"]["reasonCode"];
/** Every code of a cancellation as it is read back (the system's own included). */
export type CancelReason = NonNullable<S["TutoringCancellationView"]["reasonCode"]>;
export type RefundReason = S["TutoringPlatformRefundRequest"]["reasonCode"];
export type DecisionReason = S["TutoringDisputeDecisionRequest"]["reasonCode"];
export type DisputeRequest = S["TutoringDisputeRequest"];
export type DisputeReason = DisputeRequest["reasonCode"];
export type JoinTicket = S["TutoringJoinTicket"];
export type FamilyNotice = S["TutoringFamilyNotice"];
export type RefundView = S["TutoringRefundView"];

// --- the tutor's side ----------------------------------------------------------------------------------------------------
export type Lesson = S["TutoringLesson"];
export type LessonPage = S["CursorPageTutoringLesson"];
export type Wallet = S["TutorWallet"];
export type WalletBalance = S["TutorWalletBalance"];
export type WalletEntry = S["TutorWalletEntry"];
export type WalletEntryPage = S["CursorPageTutorWalletEntry"];

// --- the console -------------------------------------------------------------------------------------------------------
export type PlatformBooking = S["TutoringPlatformBooking"];
export type PlatformBookingPage = S["CursorPageTutoringPlatformBooking"];
export type PlatformRefund = S["TutoringPlatformRefund"];
export type PlatformRefundPage = S["CursorPageTutoringPlatformRefund"];
export type RefundStatus = NonNullable<PlatformRefund["status"]>;

export const BOOKING_STATUSES: readonly BookingStatus[] = ["HELD", "EXPIRED", "CONFIRMED", "IN_PROGRESS", "COMPLETED", "DISPUTED", "CANCELLED", "REFUNDED"];
export const REFUND_STATUSES: readonly RefundStatus[] = ["REQUESTED", "APPROVED", "RECORDED"];

/** The reason codes each role may give when it cancels (the API's closed lists: `CancelReason.allowedFor`). */
export const FAMILY_CANCEL_REASONS = ["SCHEDULE_CHANGE", "NO_LONGER_NEEDED", "LEARNER_UNWELL", "TECHNICAL_PROBLEM", "OTHER"] as const satisfies readonly FamilyCancelReason[];
export const TUTOR_CANCEL_REASONS = ["TUTOR_UNAVAILABLE", "TECHNICAL_PROBLEM", "OTHER"] as const satisfies readonly TutorCancelReason[];
export const PLATFORM_CANCEL_REASONS = ["SAFETY", "TUTOR_SUSPENDED", "PLATFORM_ERROR", "TECHNICAL_PROBLEM", "OTHER"] as const satisfies readonly PlatformCancelReason[];
export const DISPUTE_REASONS = ["TUTOR_ABSENT", "LESSON_CUT_SHORT", "TECHNICAL_PROBLEM", "NOT_AS_DESCRIBED", "CONDUCT", "OTHER"] as const satisfies readonly DisputeReason[];
/** The API's closed lists for these two (`TutoringPlatformRefundReason`, `TutoringDisputeDecisionReason`). */
export const REFUND_REASONS = ["SERVICE_FAILURE", "SAFETY", "PLATFORM_ERROR", "GOODWILL", "OTHER"] as const satisfies readonly RefundReason[];
export const DECISION_REASONS = ["TUTOR_ABSENT", "LESSON_CUT_SHORT", "TECHNICAL_PROBLEM", "NOT_AS_DESCRIBED", "CONDUCT", "NO_FAULT_FOUND", "OTHER"] as const satisfies readonly DecisionReason[];
export const WALLET_ENTRY_TYPES = ["EARNING_PENDING", "COMMISSION", "EARNING_RELEASED", "REVERSAL", "COMMISSION_REVERSAL", "PAYOUT", "PAYOUT_RETURNED"] as const;
