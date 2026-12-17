/**
 * The calls of individual online lessons (M46w): holding and paying for a lesson, "My lessons", the classroom's seat, the tutor's
 * lessons and wallet, and the console's bookings and refunds. Everything a family reads here names a child (first name) and
 * a tutor and is personal: it lives in TanStack memory only, briefly (`LESSONS_GC_MS`), under keys that hold ids, a scope
 * and a cursor, never in storage, an address, a title, a toast or a log. The classroom's token is **not** here as a query:
 * `joinLesson` is only ever called from a mutation with `gcTime: 0`, and its answer is held in component state.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { RescheduleReasonCode } from "./ops";
import type { BookingCreate, DisputeDecisionReason, DisputeRequest, FamilyCancelReason, PlatformCancelReason, PlatformRefundReason, TutorCancelReason } from "./types";

/** A family's or a tutor's lessons stay in memory for three minutes after the screen is left. */
export const LESSONS_GC_MS = 3 * 60_000;
/** The console's lists and the finance queue: a minute. */
export const OPS_GC_MS = 60_000;
/** A page of lessons. */
export const LESSONS_PAGE = 20;
/** How often a held booking is read again while its hold runs (the API decides when it is over). */
export const HOLD_POLL_MS = 30_000;

export type LessonScope = "UPCOMING" | "PAST";

export const lk = {
  root: ["lessons"] as const,
  family: ["lessons", "family"] as const,
  list: (scope: LessonScope, learnerId: string | undefined) => ["lessons", "family", "list", scope, learnerId ?? "all"] as const,
  booking: (bookingId: string) => ["lessons", "family", "booking", bookingId] as const,
  receipt: (bookingId: string) => ["lessons", "family", "receipt", bookingId] as const,
  notice: ["lessons", "family-notice"] as const,
  tutorList: (scope: LessonScope) => ["lessons", "tutor", "list", scope] as const,
  tutorRoot: ["lessons", "tutor"] as const,
  wallet: ["lessons", "tutor", "wallet"] as const,
  walletEntries: ["lessons", "tutor", "wallet", "entries"] as const,
  opsBookings: (filters: object) => ["lessons", "ops", "bookings", filters] as const,
  opsBooking: (bookingId: string) => ["lessons", "ops", "booking", bookingId] as const,
  opsRefunds: (status: string) => ["lessons", "ops", "refunds", status] as const,
  opsRoot: ["lessons", "ops"] as const,
};

const api = () => getBrowserApi();

// --- the family -----------------------------------------------------------------------------------------------------------

export async function fetchBookings(scope: LessonScope, learnerId: string | undefined, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutoring/bookings", { params: { query: { scope, learnerId, cursor, limit: LESSONS_PAGE } } }));
}

export async function fetchBooking(bookingId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/bookings/{bookingId}", { params: { path: { bookingId } } }));
}

/** Holds the slot. The answer carries ids, times and the price only (it is idempotent, so it holds no name). */
export async function holdBooking(body: BookingCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/bookings", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function cancelBooking(bookingId: string, reasonCode: FamilyCancelReason) {
  return unwrap(await api().POST("/api/v1/tutoring/bookings/{bookingId}/cancel", { params: { path: { bookingId } }, body: { reasonCode } }));
}

/** Not idempotent (a repeat is 409): no `Idempotency-Key`. */
export async function disputeBooking(bookingId: string, body: DisputeRequest) {
  return unwrap(await api().POST("/api/v1/tutoring/bookings/{bookingId}/dispute", { params: { path: { bookingId } }, body }));
}

/** A seat in the classroom. The answer holds the provider's token: the caller keeps it in memory and nowhere else. */
export async function joinLesson(bookingId: string, observe: boolean) {
  return unwrap(await api().POST("/api/v1/tutoring/bookings/{bookingId}/join", { params: { path: { bookingId } }, body: { observe } }));
}

/** The receipt of a paid lesson: reference, receipt number, tutor, times, amount, provider and refund. No child's name, no contact. */
export async function fetchReceipt(bookingId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/bookings/{bookingId}/receipt", { params: { path: { bookingId } } }));
}

export const fetchFamilyNotice = async () => unwrap(await api().GET("/api/v1/tutoring/family-notice"));

export async function acceptFamilyNotice(versionId: string) {
  ensureOk(await api().POST("/api/v1/tutoring/family-notice/accept", { body: { versionId } }));
}

// --- the tutor ------------------------------------------------------------------------------------------------------------

export async function fetchLessons(scope: LessonScope, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutoring/lessons", { params: { query: { scope, cursor, limit: LESSONS_PAGE } } }));
}

export async function cancelLesson(bookingId: string, reasonCode: TutorCancelReason) {
  return unwrap(await api().POST("/api/v1/tutoring/lessons/{bookingId}/cancel", { params: { path: { bookingId } }, body: { reasonCode } }));
}

export const fetchWallet = async () => unwrap(await api().GET("/api/v1/tutoring/wallet"));

export async function fetchWalletEntries(cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutoring/wallet/entries", { params: { query: { cursor, limit: LESSONS_PAGE } } }));
}

// --- the console ----------------------------------------------------------------------------------------------------------

export interface OpsBookingFilters {
  status?: string;
  cancelledBy?: string;
}

export async function fetchOpsBookings(filters: OpsBookingFilters, cursor: string | undefined) {
  return unwrap(
    await api().GET("/api/v1/platform/tutoring/bookings", {
      params: { query: { status: filters.status as never, cancelledBy: filters.cancelledBy as never, cursor, limit: 25 } },
    }),
  );
}

export async function fetchOpsBooking(bookingId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/bookings/{bookingId}", { params: { path: { bookingId } } }));
}

export async function opsCancelBooking(bookingId: string, reasonCode: PlatformCancelReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/bookings/{bookingId}/cancel", { params: { path: { bookingId } }, body: { reasonCode } }));
}

/** Operations move a CONFIRMED lesson that has not started to another start of the same length (a reason code; no money changes). */
export async function opsRescheduleBooking(bookingId: string, body: { startsAt: string; durationMinutes: number; reasonCode: RescheduleReasonCode }) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/bookings/{bookingId}/reschedule", { params: { path: { bookingId } }, body }));
}

export async function opsRefundBooking(bookingId: string, reasonCode: PlatformRefundReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/bookings/{bookingId}/refund", { params: { path: { bookingId } }, body: { reasonCode } }));
}

export async function opsDecideDispute(bookingId: string, outcome: "COMPLETED" | "REFUNDED", reasonCode: DisputeDecisionReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/bookings/{bookingId}/dispute-decision", { params: { path: { bookingId } }, body: { outcome, reasonCode } }));
}

export async function fetchOpsRefunds(status: string, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/refunds", { params: { query: { status: status as never, cursor, limit: 25 } } }));
}

export async function opsApproveRefund(refundId: string) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/refunds/{refundId}/approve", { params: { path: { refundId } } }));
}

export async function opsRecordRefund(refundId: string, returnReference: string) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/refunds/{refundId}/record", { params: { path: { refundId } }, body: { returnReference } }));
}
