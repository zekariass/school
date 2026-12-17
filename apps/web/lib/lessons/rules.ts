/**
 * Pure rules of individual online lessons (M46w): the address of the confirm page (ids, an instant and a length: never a name),
 * how a refusal of the hold is read, the hold's countdown, when "Join" is on, the chips, the refund line and the small
 * groupings the screens need. The API decides everything (who may book, pay, join, cancel or dispute); this file only turns what
 * it answered into what to show. Nothing here touches storage, an address or a log.
 */
import { ApiRequestError } from "@/lib/api-error";
import { hasProblemCode } from "@/lib/console/errors";
import type { Tone } from "@/lib/tutors/view";
import type { Learner } from "@/lib/tutoring/types";
import { DECISION_REASONS, type Booking, type BookingCapabilities, type BookingStatus, type RefundView } from "./types";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
export const isUuid = (value: string | null | undefined): value is string => !!value && UUID.test(value);

/** The shortest and the longest lesson length the address may name (the API's own list decides what is offered). */
export const MINUTES_MIN = 5;
export const MINUTES_MAX = 480;

export interface BookingLink {
  tutorId: string;
  serviceId: string;
  /** The slot's start as an instant (UTC), exactly as the API's slots list sent it. */
  startsAt: string;
  durationMinutes: number;
}

/** The confirm page's address: tutor id, service id, the start instant and the length. A child's name is never in it. */
export function bookingHref(link: BookingLink): string {
  return `/tutoring/book/${link.tutorId}/${link.serviceId}?start=${encodeURIComponent(link.startsAt)}&minutes=${link.durationMinutes}`;
}

/** The address read back: null for anything that is not two ids, an instant and a whole number of minutes. */
export function parseBookingLink(input: { tutorId: string | undefined; serviceId: string | undefined; start: string | null | undefined; minutes: string | null | undefined }): BookingLink | null {
  const { tutorId, serviceId, start, minutes } = input;
  if (!isUuid(tutorId) || !isUuid(serviceId) || !start || !minutes) return null;
  const time = Date.parse(start);
  if (Number.isNaN(time) || !/^\d{4}-\d{2}-\d{2}T[\d:.]+(Z|[+-]\d{2}:\d{2})$/.test(start)) return null;
  if (!/^\d{1,3}$/.test(minutes)) return null;
  const length = Number(minutes);
  if (length < MINUTES_MIN || length > MINUTES_MAX) return null;
  return { tutorId, serviceId, startsAt: new Date(time).toISOString(), durationMinutes: length };
}

/** The address of one lesson of the family (the pay step and the details). */
export const lessonHref = (bookingId: string) => `/tutoring/lessons/${bookingId}`;
/** The address of the receipt of one paid lesson. */
export const receiptHref = (bookingId: string) => `/tutoring/lessons/${bookingId}/receipt`;

/** The statuses of a lesson that was paid for at some point (a receipt exists, the API answers 404 for any without a payment of its own, and the lesson can be reported). */
const PAID_STATUSES: readonly BookingStatus[] = ["CONFIRMED", "IN_PROGRESS", "COMPLETED", "DISPUTED", "CANCELLED", "REFUNDED"];

/** Whether a receipt link is offered: the lesson was paid. A hold that ran out never was. */
export const hasReceipt = (status: BookingStatus | undefined): boolean => !!status && PAID_STATUSES.includes(status);

/** Whether "Report this lesson" is offered: a lesson (paid), never a hold (nobody paid, it is not a lesson yet). */
export const isReportableLesson = hasReceipt;

const REFERENCE = /^LSN-[A-Z0-9]{4}-[A-Z0-9]{4}$/;

/** The short readable code of a lesson (`LSN-XXXX-XXXX`) when the API sent one in that shape, else nothing (a code of another shape is never shown). */
export const referenceOf = (reference: string | undefined): string => (reference && REFERENCE.test(reference) ? reference : "");

/**
 * Whether "Watch the lesson" is offered: the API says so (`canObserve`: the join window, a learner who may still take part and a
 * verified booking adult) and the lesson's window is open. Nothing is derived from a role.
 */
export const canWatch = (lesson: { capabilities?: Pick<BookingCapabilities, "canObserve"> }, state: JoinState): boolean => state === "open" && lesson.capabilities?.canObserve === true;

/** The address of the classroom of one lesson. */
export const classroomHref = (bookingId: string) => `/tutoring/classroom/${bookingId}`;

/** An address as `getPathname` takes it: a path and, where one is needed, a query of plain strings. */
export interface PathAndQuery {
  pathname: string;
  query?: Record<string, string>;
}

/**
 * Where a person goes after the classroom (and where "Back" leads before joining): the family to My lessons, the tutor to the
 * Lessons tab of the tutor area. Both are loaded as whole documents (`components/document-link.tsx`).
 */
export function backAfterClassroom(host: boolean): PathAndQuery {
  return host ? { pathname: "/tutor/lessons" } : { pathname: "/tutoring/lessons" };
}

/** The classroom's address for a seat: the tutor's carries `host=1` and the observer's `watch=1` (they only decide where Back and Leave go, and which seat is asked for). */
export function classroomLink(bookingId: string, seat: "family" | "tutor" | "watch"): PathAndQuery {
  const pathname = classroomHref(bookingId);
  if (seat === "tutor") return { pathname, query: { host: "1" } };
  if (seat === "watch") return { pathname, query: { watch: "1" } };
  return { pathname };
}

// --- how the hold's refusal is read -----------------------------------------------------------------------------------------

export type HoldProblem = "notice" | "slotTaken" | "learnerBusy" | "tooManyHolds" | "slotNotOffered" | "notEligible" | "notBookable" | "paymentsDisabled" | "rateLimited" | "other";

/**
 * What a refused hold means for the page. `slotTaken` sends the family back to the times, `notice` opens the family notice,
 * and everything else is shown in the API's own sentence (the kind only picks the next step offered).
 */
export function holdProblemOf(error: unknown): HoldProblem {
  if (!(error instanceof ApiRequestError)) return "other";
  if (error.status === 429) return "rateLimited";
  if (hasProblemCode(error, "tutoring.family_notice_required")) return "notice";
  if (hasProblemCode(error, "tutoring.slot_taken")) return "slotTaken";
  if (hasProblemCode(error, "tutoring.learner_busy")) return "learnerBusy";
  if (hasProblemCode(error, "tutoring.too_many_holds")) return "tooManyHolds";
  if (hasProblemCode(error, "tutoring.slot_not_offered")) return "slotNotOffered";
  if (hasProblemCode(error, "tutoring.learner_not_eligible")) return "notEligible";
  if (hasProblemCode(error, "tutoring.service_not_bookable")) return "notBookable";
  if (hasProblemCode(error, "tutoring.payments_disabled")) return "paymentsDisabled";
  return "other";
}

/** A taken, not-offered or unbookable slot is a reason to look at the times again. */
export const sendsBackToTimes = (problem: HoldProblem): boolean => problem === "slotTaken" || problem === "slotNotOffered" || problem === "notBookable";

// --- the hold ---------------------------------------------------------------------------------------------------------------

/** Milliseconds left of a hold at `now` (never negative); 0 for a hold without an expiry. */
export function holdRemainingMs(holdExpiresAt: string | undefined, now: number): number {
  if (!holdExpiresAt) return 0;
  const end = Date.parse(holdExpiresAt);
  return Number.isNaN(end) ? 0 : Math.max(0, end - now);
}

/** "14:05": minutes and seconds left, rounded up to the second so it never shows 0:00 while time is left. */
export function formatCountdown(ms: number): string {
  const seconds = Math.ceil(Math.max(0, ms) / 1000);
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return `${m}:${String(s).padStart(2, "0")}`;
}

export type PayStep = "pay" | "expired" | "paid" | "over";

/**
 * Which step a booking is on from what the API says: a HELD one with `canPay` and time left is the pay step; EXPIRED, or a hold
 * whose time ran out, is expired (start again); a paid one (any status after HELD that is not EXPIRED) is paid; the rest are over.
 */
export function payStepOf(booking: Pick<Booking, "status" | "holdExpiresAt" | "capabilities">, now: number): PayStep {
  const status = booking.status;
  if (status === "EXPIRED") return "expired";
  if (status === "HELD") {
    if (holdRemainingMs(booking.holdExpiresAt, now) <= 0) return "expired";
    return booking.capabilities?.canPay === false ? "over" : "pay";
  }
  if (status === "CONFIRMED" || status === "IN_PROGRESS" || status === "COMPLETED" || status === "DISPUTED") return "paid";
  return "over";
}

// --- joining ---------------------------------------------------------------------------------------------------------------

export type JoinState = "open" | "later" | "closed";

/**
 * Whether "Join" is on. The API's `canJoin` wins; when it says no only because the answer is older than the opening time, the
 * clock may have passed `joinOpensAt` since (the join call checks again). A lesson that is not paid, or is over, never opens.
 */
export function joinStateOf(lesson: { status?: BookingStatus; endsAt?: string; capabilities?: Pick<BookingCapabilities, "canJoin" | "joinOpensAt"> }, now: number): JoinState {
  if (lesson.status !== "CONFIRMED" && lesson.status !== "IN_PROGRESS") return "closed";
  const end = lesson.endsAt ? Date.parse(lesson.endsAt) : Number.NaN;
  if (!Number.isNaN(end) && now >= end) return "closed";
  if (lesson.capabilities?.canJoin === true) return "open";
  const opens = lesson.capabilities?.joinOpensAt ? Date.parse(lesson.capabilities.joinOpensAt) : Number.NaN;
  if (!Number.isNaN(opens) && now >= opens) return "open";
  return "later";
}

/**
 * Whether a lesson page should read the booking again soon: the join window is about to open (or just did) while the answer on the
 * screen still says "not yet", so `canJoin` and `canObserve` would otherwise stay stale until the person reloads. The API decides
 * every join again; this only keeps the buttons honest.
 */
export function windowNeedsRefresh(lesson: { status?: BookingStatus; endsAt?: string; capabilities?: Pick<BookingCapabilities, "canJoin" | "joinOpensAt"> }, now: number): boolean {
  if (lesson.status !== "CONFIRMED" && lesson.status !== "IN_PROGRESS") return false;
  if (lesson.capabilities?.canJoin !== false) return false;
  const opens = lesson.capabilities.joinOpensAt ? Date.parse(lesson.capabilities.joinOpensAt) : Number.NaN;
  const end = lesson.endsAt ? Date.parse(lesson.endsAt) : Number.NaN;
  return !Number.isNaN(opens) && now >= opens - 60_000 && (Number.isNaN(end) || now < end);
}

export type JoinProblem = "notOpen" | "closed" | "notJoinable" | "learnerUnavailable" | "unavailable" | "rateLimited" | "other";

/** How a refused join reads (the sentence itself is the API's). */
export function joinProblemOf(error: unknown): JoinProblem {
  if (!(error instanceof ApiRequestError)) return "other";
  if (error.status === 429) return "rateLimited";
  if (hasProblemCode(error, "classroom.join_not_open")) return "notOpen";
  if (hasProblemCode(error, "classroom.join_closed")) return "closed";
  if (hasProblemCode(error, "tutoring.not_joinable")) return "notJoinable";
  if (hasProblemCode(error, "tutoring.learner_unavailable")) return "learnerUnavailable";
  if (hasProblemCode(error, "classroom.unavailable") || error.status === 503) return "unavailable";
  return "other";
}

/** The provider named in the join answer is only "simulated" in local and test setups (there it is a placeholder room). */
export const isSimulatedProvider = (provider: string | undefined): boolean => (provider ?? "").toUpperCase() === "SIMULATED";

// --- chips and lines --------------------------------------------------------------------------------------------------------

/** The tone of a booking's chip. The words are always there too. */
export function statusTone(status: BookingStatus | undefined): Tone {
  switch (status) {
    case "CONFIRMED":
    case "IN_PROGRESS":
    case "COMPLETED":
      return "good";
    case "CANCELLED":
    case "DISPUTED":
      return "bad";
    default:
      return "neutral";
  }
}

export const knownStatus = (status: string | undefined): BookingStatus => (["HELD", "EXPIRED", "CONFIRMED", "IN_PROGRESS", "COMPLETED", "DISPUTED", "CANCELLED", "REFUNDED"].includes(status ?? "") ? (status as BookingStatus) : "HELD");

/** Every reason code a cancellation can carry (a person's, the platform's and the system's own). */
export const CANCEL_CODES = ["SCHEDULE_CHANGE", "NO_LONGER_NEEDED", "LEARNER_UNWELL", "TUTOR_UNAVAILABLE", "TECHNICAL_PROBLEM", "OTHER", "SAFETY", "TUTOR_SUSPENDED", "PLATFORM_ERROR", "LEARNER_LINK_ENDED", "ACCOUNT_ERASED"] as const;
export type CancelCode = (typeof CANCEL_CODES)[number];

/** A cancellation's reason code the screen has words for; a code the app does not know yet is "another reason", never a raw code. */
export function knownCancelCode(code: string | undefined): CancelCode {
  return (CANCEL_CODES as readonly string[]).includes(code ?? "") ? (code as CancelCode) : "OTHER";
}

/** The settlement the API records for a settled lesson. */
export function knownSettlement(value: string | undefined): "TUTOR_PRESENT" | "TUTOR_ABSENT" | null {
  return value === "TUTOR_PRESENT" || value === "TUTOR_ABSENT" ? value : null;
}

/** A dispute's outcome: the two states a decision can leave a booking in. */
export function knownOutcome(value: string | undefined): "COMPLETED" | "REFUNDED" | null {
  return value === "COMPLETED" || value === "REFUNDED" ? value : null;
}

export type DecisionReasonCode = (typeof DECISION_REASONS)[number];

/** A decision's reason code the screen has words for; any other code (the API takes any well-formed one) is "another reason". */
export function knownDecisionReason(value: string | undefined): DecisionReasonCode {
  return (DECISION_REASONS as readonly string[]).includes(value ?? "") ? (value as DecisionReasonCode) : "OTHER";
}

/**
 * The reasons a dispute decision may give, per outcome (the API's closed lists, M47c: 400 `tutoring.dispute_reason_invalid` otherwise):
 * keeping it paid is "no fault found" or another reason; a refund is a fault or another reason.
 */
export function decisionReasonsFor(outcome: "COMPLETED" | "REFUNDED"): readonly DecisionReasonCode[] {
  return outcome === "COMPLETED" ? ["NO_FAULT_FOUND", "OTHER"] : DECISION_REASONS.filter((code) => code !== "NO_FAULT_FOUND");
}

export type RefundLine = "owed" | "approved" | "returned";

/** The refund's state as a sentence key: owed (asked for), approved by finance, returned (recorded). */
export function refundLineOf(refund: Pick<RefundView, "status"> | undefined): RefundLine | null {
  switch (refund?.status) {
    case "REQUESTED":
      return "owed";
    case "APPROVED":
      return "approved";
    case "RECORDED":
      return "returned";
    default:
      return null;
  }
}

/** A learner as one line: age and grade, from what the API sent (the first name is shown apart). */
export function learnerDetail(learner: Pick<Learner, "ageYears" | "gradeLabel">, age: (years: number) => string): string {
  return [learner.ageYears !== undefined ? age(learner.ageYears) : "", learner.gradeLabel ?? ""].filter(Boolean).join(" · ");
}

/**
 * The learner chosen when the page opens: the only one there is, else none (the adult picks; a child is never chosen for them).
 */
export function defaultLearnerId(learners: readonly Learner[] | undefined): string {
  return learners && learners.length === 1 ? (learners[0]?.id ?? "") : "";
}

/** Who a booking is for in a list: the learner's first name, else a neutral word is shown by the screen. */
export const learnerNameOf = (booking: Pick<Booking, "learner">): string => booking.learner?.firstName ?? "";

/** The learners of "My lessons" as filter choices (every learner of the adult; none is "all"). */
export function learnerFilterOptions(learners: readonly Learner[] | undefined): { id: string; name: string }[] {
  return (learners ?? []).flatMap((l) => (l.id && l.firstName ? [{ id: l.id, name: l.firstName }] : []));
}

/** The cancel window as the API reported it: whether a cancel is still free at `now` (the API refuses otherwise with its own words). */
export function cancelIsFree(caps: Pick<BookingCapabilities, "cancelFreeUntil"> | undefined, now: number): boolean | null {
  if (!caps?.cancelFreeUntil) return null;
  const until = Date.parse(caps.cancelFreeUntil);
  return Number.isNaN(until) ? null : now < until;
}

/** Whether the dispute window named by the API is still open at `now` (the API decides when it is asked). */
export function disputeWindowOpen(caps: Pick<BookingCapabilities, "disputeUntil"> | undefined, now: number): boolean {
  if (!caps?.disputeUntil) return false;
  const until = Date.parse(caps.disputeUntil);
  return !Number.isNaN(until) && now < until;
}

/** The note of a dispute is at most this long (the API allows more; this is the product's limit). */
export const DISPUTE_NOTE_MAX = 1000;
/** The reference of a return is at most this long, in the API's allowed characters. */
export const RETURN_REFERENCE_PATTERN = /^[A-Za-z0-9 ._/#:-]{1,100}$/;

export function returnReferenceProblem(value: string): "required" | "invalid" | null {
  const text = value.trim();
  if (!text) return "required";
  return RETURN_REFERENCE_PATTERN.test(text) ? null : "invalid";
}

// --- the wallet -------------------------------------------------------------------------------------------------------------

/**
 * The sign shown before a ledger entry's amount: an earning and a returned payout add, a reversal and a payout take away; the
 * commission, and an earning that moves from pending to available, are bookkeeping (no sign).
 */
export function entrySign(type: string | undefined): "+" | "-" | "" {
  if (type === "EARNING_PENDING" || type === "PAYOUT_RETURNED") return "+";
  if (type === "REVERSAL" || type === "PAYOUT") return "-";
  return "";
}

/** The wallet is empty when there are no balances at all (nothing is shown as zero money then). */
export const walletIsEmpty = (balances: readonly { pendingMinor?: number; availableMinor?: number; commissionTotalMinor?: number; payoutsTotalMinor?: number }[] | undefined): boolean =>
  !balances || balances.every((b) => !b.pendingMinor && !b.availableMinor && !b.commissionTotalMinor && !b.payoutsTotalMinor);
