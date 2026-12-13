/**
 * Pure rules of individual online lessons on the phone (M46): the route of the confirm screen (ids, an instant and a length: never
 * a name), how a refused hold is read, the hold's countdown, when "Join" is on, status tones, the refund line and the small
 * groupings the screens need. The API decides everything (who may book, pay, join, cancel or dispute); this file only turns what
 * it answered into what to show. Nothing here touches storage, a route, a log or React. Money is never computed: amounts are the
 * API's minor units, written by the screens with the record's own currency.
 */
import { ApiRequestError } from '@/lib/api-error';
import { isUuid } from '@/lib/fees/model';
import type { Learner } from '@/lib/tutoring/types';

import type { Booking, BookingCapabilities, BookingStatus, LessonLearner, Receipt, RefundView } from './types';

export { isUuid };

const hasProblemCode = (error: unknown, code: string): boolean => error instanceof ApiRequestError && error.problem?.code === code;

// --- the route of the confirm screen ------------------------------------------------------------------------------------------

/** The shortest and the longest lesson length the route may name (the API's own price list decides what is offered). */
export const MINUTES_MIN = 5;
export const MINUTES_MAX = 480;

export interface BookingLink {
  tutorId: string;
  serviceId: string;
  /** The slot's start as an instant (UTC), exactly as the API's slots list sent it. */
  startsAt: string;
  durationMinutes: number;
}

/** The route params of the confirm screen: two ids, an instant and a length. A child's or a tutor's name is never in it. */
export function bookingParams(link: BookingLink): { tutorId: string; serviceId: string; start: string; minutes: string } {
  return { tutorId: link.tutorId, serviceId: link.serviceId, start: link.startsAt, minutes: String(link.durationMinutes) };
}

/** The params read back: null for anything that is not two ids, an instant and a whole number of minutes. */
export function parseBookingParams(input: { tutorId?: string | undefined; serviceId?: string | undefined; start?: string | undefined; minutes?: string | undefined }): BookingLink | null {
  const { tutorId, serviceId, start, minutes } = input;
  if (!isUuid(tutorId) || !isUuid(serviceId) || !start || !minutes) return null;
  if (!/^\d{4}-\d{2}-\d{2}T[\d:.]+(Z|[+-]\d{2}:\d{2})$/.test(start)) return null;
  const time = Date.parse(start);
  if (Number.isNaN(time) || !/^\d{1,3}$/.test(minutes)) return null;
  const length = Number(minutes);
  if (length < MINUTES_MIN || length > MINUTES_MAX) return null;
  return { tutorId, serviceId, startsAt: new Date(time).toISOString(), durationMinutes: length };
}

// --- how the hold's refusal is read ---------------------------------------------------------------------------------------------

export type HoldProblem = 'notice' | 'slotTaken' | 'learnerBusy' | 'tooManyHolds' | 'slotNotOffered' | 'notEligible' | 'notBookable' | 'paymentsDisabled' | 'rateLimited' | 'other';

/**
 * What a refused hold means for the screen. `slotTaken` sends the family back to the times, `notice` opens the family notice,
 * and everything else is shown in the API's own sentence (the kind only picks the next step offered).
 */
export function holdProblemOf(error: unknown): HoldProblem {
  if (!(error instanceof ApiRequestError)) return 'other';
  if (error.status === 429) return 'rateLimited';
  if (hasProblemCode(error, 'tutoring.family_notice_required')) return 'notice';
  if (hasProblemCode(error, 'tutoring.slot_taken')) return 'slotTaken';
  if (hasProblemCode(error, 'tutoring.learner_busy')) return 'learnerBusy';
  if (hasProblemCode(error, 'tutoring.too_many_holds')) return 'tooManyHolds';
  if (hasProblemCode(error, 'tutoring.slot_not_offered')) return 'slotNotOffered';
  if (hasProblemCode(error, 'tutoring.learner_not_eligible')) return 'notEligible';
  if (hasProblemCode(error, 'tutoring.service_not_bookable')) return 'notBookable';
  if (hasProblemCode(error, 'tutoring.payments_disabled')) return 'paymentsDisabled';
  return 'other';
}

/** A taken, not-offered or unbookable slot is a reason to look at the times again. */
export const sendsBackToTimes = (problem: HoldProblem): boolean => problem === 'slotTaken' || problem === 'slotNotOffered' || problem === 'notBookable';

// --- the hold ---------------------------------------------------------------------------------------------------------------------

/** How often a held booking is read again while the family is on its page, and the countdown is shown. */
export const HOLD_REFRESH_MS = 30_000;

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
  return `${m}:${String(s).padStart(2, '0')}`;
}

/** The last minute of a hold is announced (once, politely) so nobody pays into a hold that is about to run out unaware. */
export const LAST_MINUTE_MS = 60_000;

/** How often a held booking whose countdown reached zero is read again, until the API says what became of it. */
export const HOLD_CHECK_MS = 5_000;

export type PayStep = 'pay' | 'checking' | 'expired' | 'paid' | 'over';

/**
 * Which step a booking is on, from what the API says: a HELD one with `canPay` and time left is the pay step; **only the API's
 * EXPIRED is "expired"** (the hold ran out: if the person did not pay, nothing was charged); a HELD one whose countdown ran out on
 * the phone's clock is `checking` (the phone's clock may be wrong, a payment may be on its way, and the server decides: the page
 * keeps asking and says nothing certain); a paid one (any status after HELD that is not EXPIRED) is paid; the rest are over.
 */
export function payStepOf(booking: Pick<Booking, 'status' | 'holdExpiresAt' | 'capabilities'>, now: number): PayStep {
  const status = booking.status;
  if (status === 'EXPIRED') return 'expired';
  if (status === 'HELD') {
    if (holdRemainingMs(booking.holdExpiresAt, now) <= 0) return 'checking';
    return booking.capabilities?.canPay === false ? 'over' : 'pay';
  }
  if (status === 'CONFIRMED' || status === 'IN_PROGRESS' || status === 'COMPLETED' || status === 'DISPUTED') return 'paid';
  return 'over';
}

// --- the confirm screen's state -----------------------------------------------------------------------------------------------------

export type ConfirmState = 'form' | 'notice' | 'held' | 'slotTaken';

/**
 * What the confirm screen shows next from the last answer of the hold: a refused hold with the notice required opens the notice,
 * a taken slot offers the times again, a made hold leaves for the lesson's page where it is paid; any other refusal stays on the
 * form with the API's sentence.
 */
export function confirmStateAfter(result: { ok: true } | { ok: false; error: unknown }): ConfirmState {
  if (result.ok) return 'held';
  const problem = holdProblemOf(result.error);
  if (problem === 'notice') return 'notice';
  if (sendsBackToTimes(problem)) return 'slotTaken';
  return 'form';
}

// --- joining ------------------------------------------------------------------------------------------------------------------------

export type JoinState = 'open' | 'later' | 'closed';

/**
 * Whether "Join" is on. The API's `canJoin` wins; when it says no only because the answer is older than the opening time, the
 * clock may have passed `joinOpensAt` since (the join call checks again, so a wrong guess is a refusal in the API's words). A
 * lesson that is not paid, or is over, never opens.
 */
export function joinStateOf(lesson: { status?: BookingStatus | undefined; endsAt?: string | undefined; capabilities?: Pick<BookingCapabilities, 'canJoin' | 'joinOpensAt'> | undefined }, now: number): JoinState {
  if (lesson.status !== 'CONFIRMED' && lesson.status !== 'IN_PROGRESS') return 'closed';
  const end = lesson.endsAt ? Date.parse(lesson.endsAt) : Number.NaN;
  if (!Number.isNaN(end) && now >= end) return 'closed';
  if (lesson.capabilities?.canJoin === true) return 'open';
  const opens = lesson.capabilities?.joinOpensAt ? Date.parse(lesson.capabilities.joinOpensAt) : Number.NaN;
  if (!Number.isNaN(opens) && now >= opens) return 'open';
  return 'later';
}

export type JoinProblem = 'notOpen' | 'closed' | 'notJoinable' | 'learnerUnavailable' | 'unavailable' | 'rateLimited' | 'other';

/** How a refused join reads (the sentence itself is the API's). */
export function joinProblemOf(error: unknown): JoinProblem {
  if (!(error instanceof ApiRequestError)) return 'other';
  if (error.status === 429) return 'rateLimited';
  if (hasProblemCode(error, 'classroom.join_not_open')) return 'notOpen';
  if (hasProblemCode(error, 'classroom.join_closed')) return 'closed';
  if (hasProblemCode(error, 'tutoring.not_joinable')) return 'notJoinable';
  if (hasProblemCode(error, 'tutoring.learner_unavailable')) return 'learnerUnavailable';
  if (hasProblemCode(error, 'classroom.unavailable') || error.status === 503) return 'unavailable';
  return 'other';
}

/** The provider named in the join answer is only "simulated" in local and test setups (there it is a placeholder room). */
export const isSimulatedProvider = (provider: string | undefined): boolean => (provider ?? '').toUpperCase() === 'SIMULATED';

/** The provider whose phone kit this app carries. Any other (not yet known) provider is shown as "update the app". */
export const isRealtimeKitProvider = (provider: string | undefined): boolean => (provider ?? '').toUpperCase() === 'REALTIMEKIT';

// --- chips and lines --------------------------------------------------------------------------------------------------------------

export type Tone = 'good' | 'bad' | 'neutral';

/** The tone of a booking's chip. The words are always there too. */
export function statusTone(status: BookingStatus | undefined): Tone {
  switch (status) {
    case 'CONFIRMED':
    case 'IN_PROGRESS':
    case 'COMPLETED':
      return 'good';
    case 'CANCELLED':
    case 'DISPUTED':
      return 'bad';
    default:
      return 'neutral';
  }
}

export const BOOKING_STATUSES: readonly BookingStatus[] = ['HELD', 'EXPIRED', 'CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'DISPUTED', 'CANCELLED', 'REFUNDED'];

/** A status this app has words for; one it does not know is shown as the neutral "held" word, never a raw code. */
export const knownStatus = (status: string | undefined): BookingStatus => (BOOKING_STATUSES.includes(status as BookingStatus) ? (status as BookingStatus) : 'HELD');

/** The statuses of a lesson that was paid for at some point (a receipt exists, the API answers 404 for any without a payment of its own, and the lesson can be reported). */
const PAID_STATUSES: readonly BookingStatus[] = ['CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'DISPUTED', 'CANCELLED', 'REFUNDED'];

/** Whether a receipt link is offered: the lesson was paid. A hold that ran out never was. */
export const hasReceipt = (status: BookingStatus | undefined): boolean => !!status && PAID_STATUSES.includes(status);

/** Whether "Report this lesson" is offered: a lesson (paid), never a hold (nobody paid, it is not a lesson yet). */
export const isReportableLesson = hasReceipt;

const REFERENCE = /^LSN-[A-Z0-9]{4}-[A-Z0-9]{4}$/;

/** The short readable code of a lesson (`LSN-XXXX-XXXX`) when the API sent one in that shape, else nothing (a code of another shape is never shown). */
export const referenceOf = (reference: string | undefined): string => (reference && REFERENCE.test(reference) ? reference : '');

/**
 * Whether "Watch the lesson" is offered: the API says so (`canObserve`: the join window, a learner who may still take part and a
 * verified booking adult) and the lesson's window is open. Nothing is derived from a role.
 */
export const canWatch = (lesson: { capabilities?: Pick<BookingCapabilities, 'canObserve'> | undefined }, state: JoinState): boolean => state === 'open' && lesson.capabilities?.canObserve === true;

/**
 * Whether a lesson screen should read the booking again soon: the join window is about to open (or just did) while the answer on the
 * screen still says "not yet", so `canJoin` and `canObserve` would otherwise stay stale until the person leaves and returns. The API
 * decides every join again; this only keeps the buttons honest.
 */
export function windowNeedsRefresh(lesson: { status?: BookingStatus | undefined; endsAt?: string | undefined; capabilities?: Pick<BookingCapabilities, 'canJoin' | 'joinOpensAt'> | undefined }, now: number): boolean {
  if (lesson.status !== 'CONFIRMED' && lesson.status !== 'IN_PROGRESS') return false;
  if (lesson.capabilities?.canJoin !== false) return false;
  const opens = lesson.capabilities.joinOpensAt ? Date.parse(lesson.capabilities.joinOpensAt) : Number.NaN;
  const end = lesson.endsAt ? Date.parse(lesson.endsAt) : Number.NaN;
  return !Number.isNaN(opens) && now >= opens - 60_000 && (Number.isNaN(end) || now < end);
}

export const RECEIPT_FIELDS = ['number', 'reference', 'service', 'tutor', 'when', 'length', 'amount', 'paid', 'provider', 'providerReference', 'status', 'refund'] as const;
export type ReceiptField = (typeof RECEIPT_FIELDS)[number];

/**
 * The facts of a receipt in the order a receipt is read, only those the API sent (a reference of another shape is left out; no
 * child's name and no contact are part of a receipt). Service, tutor, when, length, amount and status are always there.
 */
export function receiptFields(receipt: Pick<Receipt, 'number' | 'bookingReference' | 'paidAt' | 'providerCode' | 'providerReference' | 'refund'>): ReceiptField[] {
  return [
    ...(receipt.number ? (['number'] as const) : []),
    ...(referenceOf(receipt.bookingReference) ? (['reference'] as const) : []),
    'service',
    'tutor',
    'when',
    'length',
    'amount',
    ...(receipt.paidAt ? (['paid'] as const) : []),
    ...(receipt.providerCode ? (['provider'] as const) : []),
    ...(receipt.providerReference ? (['providerReference'] as const) : []),
    'status',
    ...(refundLineOf(receipt.refund) ? (['refund'] as const) : []),
  ];
}

/** Whether a receipt read failed because the lesson has no payment of its own (the API's 404 `tutoring.receipt_not_found`), as opposed to any other 404 ("nothing here"). */
export const isReceiptMissing = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 404 && error.problem?.code === 'tutoring.receipt_not_found';

/** Every reason code a cancellation can carry (a person's, the platform's and the system's own). */
export const CANCEL_CODES = ['SCHEDULE_CHANGE', 'NO_LONGER_NEEDED', 'LEARNER_UNWELL', 'TUTOR_UNAVAILABLE', 'TECHNICAL_PROBLEM', 'OTHER', 'SAFETY', 'TUTOR_SUSPENDED', 'PLATFORM_ERROR', 'LEARNER_LINK_ENDED', 'ACCOUNT_ERASED'] as const;
export type CancelCode = (typeof CANCEL_CODES)[number];

/** A cancellation's reason code the screen has words for; a code the app does not know yet is "another reason", never a raw code. */
export const knownCancelCode = (code: string | undefined): CancelCode => ((CANCEL_CODES as readonly string[]).includes(code ?? '') ? (code as CancelCode) : 'OTHER');

export type CancelledBy = 'FAMILY' | 'TUTOR' | 'PLATFORM';
export const knownCancelledBy = (value: string | undefined): CancelledBy | null => (value === 'FAMILY' || value === 'TUTOR' || value === 'PLATFORM' ? value : null);

/** A dispute's outcome: the two states a decision can leave a booking in. */
export const knownOutcome = (value: string | undefined): 'COMPLETED' | 'REFUNDED' | null => (value === 'COMPLETED' || value === 'REFUNDED' ? value : null);

export type RefundLine = 'owed' | 'approved' | 'returned';

/** The refund's state as a sentence key: owed (asked for), approved by finance, returned (recorded). */
export function refundLineOf(refund: Pick<RefundView, 'status'> | undefined): RefundLine | null {
  switch (refund?.status) {
    case 'REQUESTED':
      return 'owed';
    case 'APPROVED':
      return 'approved';
    case 'RECORDED':
      return 'returned';
    default:
      return null;
  }
}

/** Whether a cancel is still free at `now` (the API refuses otherwise with its own words); null when the API gave no time. */
export function cancelIsFree(caps: Pick<BookingCapabilities, 'cancelFreeUntil'> | undefined, now: number): boolean | null {
  if (!caps?.cancelFreeUntil) return null;
  const until = Date.parse(caps.cancelFreeUntil);
  return Number.isNaN(until) ? null : now < until;
}

/** Whether the dispute window the API named is still open at `now` (the API decides when it is asked). */
export function disputeWindowOpen(caps: Pick<BookingCapabilities, 'disputeUntil'> | undefined, now: number): boolean {
  if (!caps?.disputeUntil) return false;
  const until = Date.parse(caps.disputeUntil);
  return !Number.isNaN(until) && now < until;
}

/** A dispute's note is at most this long (the product's limit). */
export const DISPUTE_NOTE_MAX = 1000;

// --- learners ----------------------------------------------------------------------------------------------------------------------------

/** The learner chosen when the screen opens: the only one there is, else none (the adult picks; a child is never chosen for them). */
export const defaultLearnerId = (learners: readonly Learner[] | undefined): string => (learners && learners.length === 1 ? (learners[0]?.id ?? '') : '');

/** The learners of "My lessons" as filter choices (every learner of the adult that has a name). */
export const learnerFilterOptions = (learners: readonly Learner[] | undefined): { id: string; name: string }[] =>
  (learners ?? []).flatMap((learner) => (learner.id && learner.firstName ? [{ id: learner.id, name: learner.firstName }] : []));

/** The first name of a booking's learner, empty when the learner is gone (the screen then says "the learner"). */
export const learnerNameOf = (booking: Pick<Booking, 'learner'>): string => booking.learner?.firstName ?? '';

/** The age bands the tutor's view carries; an unknown one is shown as no band at all. */
export const AGE_BANDS = ['UNDER_6', 'AGE_6_TO_9', 'AGE_10_TO_12', 'AGE_13_TO_15', 'AGE_16_TO_17', 'MINOR', 'ADULT'] as const;
export const knownAgeBand = (band: LessonLearner['ageBand'] | string | undefined): (typeof AGE_BANDS)[number] | null => ((AGE_BANDS as readonly string[]).includes(band ?? '') ? (band as (typeof AGE_BANDS)[number]) : null);

// --- the wallet ----------------------------------------------------------------------------------------------------------------------------

/**
 * The sign before a ledger entry's amount: an earning and a returned payout add, a reversal and a payout take away; the commission
 * and an earning that moves from pending to available are bookkeeping (no sign).
 */
export function entrySign(type: string | undefined): '+' | '-' | '' {
  if (type === 'EARNING_PENDING' || type === 'PAYOUT_RETURNED') return '+';
  if (type === 'REVERSAL' || type === 'PAYOUT') return '-';
  return '';
}

/** The entry types the screen has words for; any other is shown as "Other entry". */
export const ENTRY_TYPES = ['EARNING_PENDING', 'COMMISSION', 'EARNING_RELEASED', 'REVERSAL', 'COMMISSION_REVERSAL', 'PAYOUT', 'PAYOUT_RETURNED'] as const;
export const knownEntryType = (type: string | undefined): (typeof ENTRY_TYPES)[number] | 'OTHER' => ((ENTRY_TYPES as readonly string[]).includes(type ?? '') ? (type as (typeof ENTRY_TYPES)[number]) : 'OTHER');

/** The wallet is empty when there are no balances at all (nothing is shown as zero money then). */
export const walletIsEmpty = (balances: readonly { pendingMinor?: number | undefined; availableMinor?: number | undefined; commissionTotalMinor?: number | undefined; payoutsTotalMinor?: number | undefined }[] | undefined): boolean =>
  !balances || balances.every((balance) => !balance.pendingMinor && !balance.availableMinor && !balance.commissionTotalMinor && !balance.payoutsTotalMinor);

/** The most pages of a list read on a phone (the API pages at 20). */
export const PAGE_SIZE = 20;
export const MAX_PAGES = 10;

export function nextPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}

// --- "today" and "tomorrow" on a lesson row ----------------------------------------------------------------------------------

/** The Gregorian civil day of an instant in a zone, as a day count (calendar-free: only "same day" and "next day" are asked). */
function civilDay(ms: number, zone: string): number {
  const parts = new Intl.DateTimeFormat('en-US', { timeZone: zone, year: 'numeric', month: 'numeric', day: 'numeric' }).formatToParts(ms);
  const part = (type: string) => Number(parts.find((p) => p.type === type)?.value);
  return Date.UTC(part('year'), part('month') - 1, part('day')) / 86_400_000;
}

/**
 * Whether a lesson starts today or tomorrow in the viewer's zone (never the phone's when the place is known), else null. Days are
 * counted on the civil date, so a lesson at 00:30 tomorrow is "tomorrow" even when it is only an hour away. Unknown instants and
 * lessons already started are null.
 */
export function dayLabelOf(startsAt: string | undefined, now: number, zone: string): 'today' | 'tomorrow' | null {
  const start = startsAt ? Date.parse(startsAt) : Number.NaN;
  if (Number.isNaN(start) || start < now) return null;
  const diff = civilDay(start, zone) - civilDay(now, zone);
  return diff === 0 ? 'today' : diff === 1 ? 'tomorrow' : null;
}

/** The statuses of a lesson that can still take place (an unpaid hold, a paid lesson, one in progress); every other status is over. */
const LIVE_STATUSES: readonly BookingStatus[] = ['HELD', 'CONFIRMED', 'IN_PROGRESS'];

/**
 * The "today" or "tomorrow" tag of a lesson row: `dayLabelOf` for a lesson that can still happen, null for one that is over (an
 * expired hold, a cancelled, refunded, disputed or completed lesson says nothing about the day, even when its start is still ahead).
 */
export function lessonDayLabel(lesson: { status?: BookingStatus | undefined; startsAt?: string | undefined }, now: number, zone: string): 'today' | 'tomorrow' | null {
  if (!lesson.status || !LIVE_STATUSES.includes(lesson.status)) return null;
  return dayLabelOf(lesson.startsAt, now, zone);
}
