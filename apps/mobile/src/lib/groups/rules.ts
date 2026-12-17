/**
 * Pure rules of the group classes on the phone (M47): the routes (ids only, never a name), who a class is for (D64: adults or
 * children, never both), how a weekly time is described, how a refused hold is read, what an enrolment's status allows, when Join
 * is on, the search form and the tutor's forms. The API decides everything (who may enrol, pay, join, cancel); this file only turns
 * what it answered into what to show. Nothing here touches storage, a route's content, a log or React. Money is never computed:
 * amounts are the API's minor units, written by the screens with the record's own currency (a total the API did not send is not shown).
 */
import { ApiRequestError } from '@/lib/api-error';
import { weekdayOf } from '@/lib/calendar/civil';
import { zonedParts } from '@/lib/calendar/zone';
import { isUuid } from '@/lib/fees/model';
import { minutesOf, rowInstant } from '@/lib/home/rules';
import { CANCEL_CODES } from '@/lib/lessons/rules';
import { EMPTY_FILTERS, filterProblems, parseAmount, type Currency, type FilterProblems } from '@/lib/tutor-directory/model';
import { minorToDecimalText } from '@/lib/fees/money';
import type { Learner } from '@/lib/tutoring/types';
import { dayIn } from '@/lib/tutoring/week';

import {
  CHILD_AGE_GROUPS,
  CLASS_REVIEW_REASONS,
  type AgeGroup,
  type ClassCreate,
  type ClassReviewReason,
  type ClassMine,
  type ClassUpdate,
  type EnrolmentStatus,
  type GroupEnrolment,
  type GroupSearchParams,
  type GroupSession,
  type MediaFormat,
  type SectionCreate,
  type SectionMine,
  type SectionStatus,
  type SessionStatus,
  type WeeklyTime,
} from './types';

export { isUuid };

const hasProblemCode = (error: unknown, code: string): boolean => error instanceof ApiRequestError && error.problem?.code === code;

// --- the routes (ids only) -------------------------------------------------------------------------------------------------------

/** The confirm screen's route: the class in the path, the chosen weekly time in `section`. Two ids, nothing else. */
export const enrolParams = (classId: string, sectionId: string): { classId: string; section: string } => ({ classId, section: sectionId });

/** The route read back: null for anything that is not two ids. */
export function parseEnrolParams(input: { classId?: string | undefined; section?: string | undefined }): { classId: string; sectionId: string } | null {
  return isUuid(input.classId) && isUuid(input.section) ? { classId: input.classId, sectionId: input.section } : null;
}

export type GroupSeat = 'family' | 'watch' | 'tutor';

/** The classroom's route params for one group session: the id and, as a plain flag, which seat is asked for (the API gives the seat). */
export function groupRoomParams(sessionId: string, seat: GroupSeat): { sessionId: string; host?: string; watch?: string } {
  if (seat === 'tutor') return { sessionId, host: '1' };
  if (seat === 'watch') return { sessionId, watch: '1' };
  return { sessionId };
}

// --- who a class is for (D64) ------------------------------------------------------------------------------------------------------

export type AgeKind = 'adults' | 'children' | 'mixed' | 'none';

/** A class is for adults (exactly ADULT) or for children (children's groups only); anything else is not a valid class. */
export function ageKind(groups: readonly AgeGroup[] | undefined): AgeKind {
  const list = groups ?? [];
  if (list.length === 0) return 'none';
  const adult = list.includes('ADULT');
  if (adult && list.every((group) => group === 'ADULT')) return 'adults';
  return adult ? 'mixed' : 'children';
}

/**
 * Whether a learner fits a class by age: a child (`minor`) takes part in a children's class, an adult in an adult one. A class the
 * API sends without a valid age rule is left to the API (it refuses an unfit learner with 422 `tutoring.learner_not_eligible`), as is
 * the tutor's check for teaching children, which the phone cannot see.
 */
export function learnerFits(learner: Pick<Learner, 'minor'>, groups: readonly AgeGroup[] | undefined): boolean {
  const kind = ageKind(groups);
  if (kind === 'adults') return learner.minor !== true;
  if (kind === 'children') return learner.minor === true;
  return true;
}

export type MismatchReason = 'adultInChildrenClass' | 'childInAdultClass';

/** The learners the class takes and the ones it does not (with why), in the order the API sent them. */
export function splitByAge<L extends Pick<Learner, 'minor'>>(learners: readonly L[], groups: readonly AgeGroup[] | undefined): { eligible: L[]; ineligible: { learner: L; reason: MismatchReason }[] } {
  const eligible: L[] = [];
  const ineligible: { learner: L; reason: MismatchReason }[] = [];
  for (const learner of learners) {
    if (learnerFits(learner, groups)) eligible.push(learner);
    else ineligible.push({ learner, reason: learner.minor === true ? 'childInAdultClass' : 'adultInChildrenClass' });
  }
  return { eligible, ineligible };
}

/** The learner chosen when the screen opens: the only eligible one, else none (the adult picks; a child is never chosen for them). */
export const defaultEligibleId = (eligible: readonly Pick<Learner, 'id'>[]): string => (eligible.length === 1 ? (eligible[0]?.id ?? '') : '');

/** "Add myself" is offered in an adult class when the adult is not on the list of learners yet. */
export const mayAddSelf = (groups: readonly AgeGroup[] | undefined, learners: readonly Pick<Learner, 'kind'>[]): boolean => ageKind(groups) === 'adults' && !learners.some((learner) => learner.kind === 'SELF');

/** The children's age groups a class card or page names, in the API's order, without ADULT. */
export const childGroupsOf = (groups: readonly AgeGroup[] | undefined): AgeGroup[] => CHILD_AGE_GROUPS.filter((group) => (groups ?? []).includes(group));

// --- weekly times ---------------------------------------------------------------------------------------------------------------------

/** The ISO weekday (1 = Monday) of an instant in a zone: the weekday the person sees the first class on. */
export function isoDayIn(instant: string, zone: string): number {
  const weekday = weekdayOf(dayIn(instant, zone));
  return weekday === 0 ? 7 : weekday;
}

/** Soonest first class first (the API already orders them; this keeps a changed order from reordering the screen). */
export function soonestFirst(times: readonly WeeklyTime[] | undefined): WeeklyTime[] {
  return [...(times ?? [])].sort((a, b) => Date.parse(a.firstSessionAt ?? '') - Date.parse(b.firstSessionAt ?? ''));
}

/** The times a card shows, and a class screen shows before "more times". */
export const CARD_TIMES = 3;

export function splitTimes(times: readonly WeeklyTime[], shown: number, showAll: boolean): { shown: WeeklyTime[]; hidden: number } {
  if (showAll || times.length <= shown) return { shown: [...times], hidden: 0 };
  return { shown: times.slice(0, shown), hidden: times.length - shown };
}

/** The total of a weekly time: the API's own figure. Nothing is computed on the phone: without it no total is shown. */
export const totalOf = (time: Pick<WeeklyTime, 'totalMinor'>): number | undefined => time.totalMinor;

/** The price of a class a card or heading shows: the soonest time's copied price, else the class's own. */
export const shownPrice = (times: readonly WeeklyTime[] | undefined, classPrice: number | undefined): number | undefined => soonestFirst(times)[0]?.pricePerSessionMinor ?? classPrice;

export const isFullTime = (time: Pick<WeeklyTime, 'seatsLeft'>): boolean => (time.seatsLeft ?? 0) <= 0;

/** The weekly time of an enrolment by its id (the confirm screen's `section`), if the class still offers it. */
export const timeById = (times: readonly WeeklyTime[] | undefined, sectionId: string): WeeklyTime | undefined => (times ?? []).find((time) => time.id === sectionId);

// --- the search form --------------------------------------------------------------------------------------------------------------------

export interface GroupFilterDraft {
  q: string;
  subjectId: string;
  levelId: string;
  /** Who it is for: adults, or one children's age group. */
  ageGroup: AgeGroup | '';
  mediaFormat: MediaFormat | '';
  /** M47d: classes at a place instead of online ones (the API's default search is the online classes, so a family asks for these). */
  atHome: boolean;
  minPrice: string;
  maxPrice: string;
  day: string;
  timeFrom: string;
  timeTo: string;
  seatsAvailable: boolean;
  /** A tutor chosen from a card ("only this tutor"), with the name shown on the chip. */
  tutorId: string;
  tutorName: string;
}

export const EMPTY_GROUP_FILTERS: GroupFilterDraft = {
  q: '',
  subjectId: '',
  levelId: '',
  ageGroup: '',
  mediaFormat: '',
  atHome: false,
  minPrice: '',
  maxPrice: '',
  day: '',
  timeFrom: '',
  timeTo: '',
  seatsAvailable: false,
  tutorId: '',
  tutorName: '',
};

/** The same checks as the tutor search: words of 2 to 80 characters, a price range, a time window with both ends. */
export function groupFilterProblems(draft: GroupFilterDraft, currency: Currency | undefined): FilterProblems {
  return filterProblems({ ...EMPTY_FILTERS, q: draft.q, minPrice: draft.minPrice, maxPrice: draft.maxPrice, timeFrom: draft.timeFrom, timeTo: draft.timeTo }, currency);
}

/** The number of filters other than the words that are set (the badge of the filter button). */
export const activeGroupFilters = (draft: GroupFilterDraft): number => Object.entries(draft).filter(([key, value]) => key !== 'q' && key !== 'tutorName' && value !== '' && value !== false).length;

/** What is sent: only what was chosen. Amounts need the country's currency (minor units); a price filter without one is left out. */
export function toGroupParams(draft: GroupFilterDraft, currency: Currency | undefined): GroupSearchParams {
  const params: GroupSearchParams = {};
  const q = draft.q.trim();
  if (q) params.q = q;
  if (isUuid(draft.subjectId)) params.subjectId = draft.subjectId;
  if (isUuid(draft.levelId)) params.levelId = draft.levelId;
  if (draft.ageGroup) params.ageGroup = draft.ageGroup;
  // A class at a place has no classroom format: the two never go together. The search is online unless the family asks for HOME.
  if (draft.atHome) params.deliveryMode = 'HOME';
  else if (draft.mediaFormat) params.mediaFormat = draft.mediaFormat;
  if (isUuid(draft.tutorId)) params.tutorId = draft.tutorId;
  // A class at a place has no price through the platform: the price range is not sent with it.
  if (currency && !draft.atHome) {
    const min = draft.minPrice.trim() ? parseAmount(draft.minPrice, currency.minorUnits) : null;
    const max = draft.maxPrice.trim() ? parseAmount(draft.maxPrice, currency.minorUnits) : null;
    if (min !== null) params.minPrice = min;
    if (max !== null) params.maxPrice = max;
  }
  if (/^[1-7]$/.test(draft.day)) params.day = Number(draft.day);
  if (draft.timeFrom && draft.timeTo) {
    params.timeFrom = draft.timeFrom;
    params.timeTo = draft.timeTo;
  }
  if (draft.seatsAvailable) params.seatsAvailable = true;
  return params;
}

// --- how a refused hold is read ------------------------------------------------------------------------------------------------------------

export type GroupHoldProblem = 'notice' | 'sectionFull' | 'closed' | 'alreadyEnrolled' | 'learnerBusy' | 'tooManyHolds' | 'notEligible' | 'paymentsDisabled' | 'gone' | 'learnerGone' | 'rateLimited' | 'other';

/** What a refused hold means for the screen. Full, closed and gone send the family back to the times; the sentence itself is the API's. */
export function groupHoldProblemOf(error: unknown): GroupHoldProblem {
  if (!(error instanceof ApiRequestError)) return 'other';
  if (error.status === 429) return 'rateLimited';
  if (hasProblemCode(error, 'tutoring.family_notice_required')) return 'notice';
  if (hasProblemCode(error, 'tutoring.section_full')) return 'sectionFull';
  if (hasProblemCode(error, 'tutoring.enrolment_closed')) return 'closed';
  if (hasProblemCode(error, 'tutoring.already_enrolled')) return 'alreadyEnrolled';
  if (hasProblemCode(error, 'tutoring.learner_busy')) return 'learnerBusy';
  if (hasProblemCode(error, 'tutoring.too_many_holds')) return 'tooManyHolds';
  if (hasProblemCode(error, 'tutoring.learner_not_eligible')) return 'notEligible';
  if (hasProblemCode(error, 'tutoring.payments_disabled')) return 'paymentsDisabled';
  if (hasProblemCode(error, 'tutoring.group_section_not_found')) return 'gone';
  if (hasProblemCode(error, 'tutoring.learner_not_found')) return 'learnerGone';
  return 'other';
}

/** A full, closed or vanished time is a reason to look at the times again (they are read again). */
export const groupSendsBackToTimes = (problem: GroupHoldProblem): boolean => problem === 'sectionFull' || problem === 'closed' || problem === 'gone';

export type EnrolState = 'form' | 'notice' | 'held' | 'times';

/** What the confirm screen shows next from the last answer of the hold. */
export function enrolStateAfter(result: { ok: true } | { ok: false; error: unknown }): EnrolState {
  if (result.ok) return 'held';
  const problem = groupHoldProblemOf(result.error);
  if (problem === 'notice') return 'notice';
  return groupSendsBackToTimes(problem) ? 'times' : 'form';
}

/** The body of the hold: ids only (no name, no price, no zone). */
export const holdBody = (input: { learnerId: string; sectionId: string }): { learnerId: string; sectionId: string } => ({ learnerId: input.learnerId, sectionId: input.sectionId });

// --- an enrolment ------------------------------------------------------------------------------------------------------------------------------

export type GroupPayStep = 'pay' | 'checking' | 'expired' | 'paid' | 'over';

/**
 * Which step an enrolment is on, from what the API says and never from the phone's clock alone: **only the API's EXPIRED is "expired"**
 * ("the hold ran out; if you did not pay, nothing was charged"); a HELD one that cannot be paid (`canPay: false`: a payment for it has
 * started) or whose countdown reached zero on this phone (the phone's clock may be wrong and a payment may be on its way) is `checking`,
 * and the screen keeps asking the server; a HELD one with time left and `canPay` is the pay step; a paid one is paid.
 */
export function groupPayStepOf(enrolment: Pick<GroupEnrolment, 'status' | 'holdExpiresAt' | 'capabilities'>, now: number): GroupPayStep {
  const status = enrolment.status;
  if (status === 'EXPIRED') return 'expired';
  if (status === 'HELD') {
    const end = enrolment.holdExpiresAt ? Date.parse(enrolment.holdExpiresAt) : Number.NaN;
    if (Number.isNaN(end) || end - now <= 0) return 'checking';
    return enrolment.capabilities?.canPay === false ? 'checking' : 'pay';
  }
  if (status === 'CONFIRMED' || status === 'COMPLETED') return 'paid';
  return 'over';
}

export const ENROLMENT_STATUSES: readonly EnrolmentStatus[] = ['HELD', 'EXPIRED', 'CONFIRMED', 'COMPLETED', 'CANCELLED', 'REFUNDED'];
export const SECTION_STATUSES: readonly SectionStatus[] = ['DRAFT', 'OPEN', 'MIN_REACHED', 'FULL', 'RUNNING', 'COMPLETED', 'CANCELLED'];
export const SESSION_STATUSES: readonly SessionStatus[] = ['SCHEDULED', 'COMPLETED', 'TUTOR_ABSENT', 'CANCELLED'];

/** A status this app knows, else null: the screen then shows a neutral label (never "Place held" for something it cannot read). */
export const knownEnrolmentStatus = (status: string | undefined): EnrolmentStatus | null => (ENROLMENT_STATUSES.includes(status as EnrolmentStatus) ? (status as EnrolmentStatus) : null);
export const knownSectionStatus = (status: string | undefined): SectionStatus => (SECTION_STATUSES.includes(status as SectionStatus) ? (status as SectionStatus) : 'DRAFT');
/** The reason a reviewer gave for returning a class to its draft (D67): a code the app has words for, else the generic one. */
export const knownReviewReason = (code: string | undefined): ClassReviewReason => (CLASS_REVIEW_REASONS.includes(code as ClassReviewReason) ? (code as ClassReviewReason) : 'OTHER');
export const knownSessionStatus = (status: string | undefined): SessionStatus => (SESSION_STATUSES.includes(status as SessionStatus) ? (status as SessionStatus) : 'SCHEDULED');

export type Tone = 'good' | 'bad' | 'neutral';

/** Whether a payment is the one of this enrolment (a route that names another payable is shown without the way back to the place). */
export const paymentIsForEnrolment = (payment: { payableType?: string | undefined; payableId?: string | undefined }, enrolmentId: string): boolean => payment.payableType === 'GROUP_ENROLMENT' && payment.payableId === enrolmentId;

/** How long after its hold ended an EXPIRED enrolment that has a payment is still read again: a payment may have arrived late and be returned. */
export const EXPIRED_WATCH_MS = 10 * 60_000;

/** An EXPIRED enrolment with a payment is read again for a little while, so a late payment (REFUNDED) shows up without a reload. */
export function expiredNeedsWatch(enrolment: Pick<GroupEnrolment, 'status' | 'paymentId' | 'holdExpiresAt'>, now: number): boolean {
  if (enrolment.status !== 'EXPIRED' || !isUuid(enrolment.paymentId)) return false;
  const end = enrolment.holdExpiresAt ? Date.parse(enrolment.holdExpiresAt) : Number.NaN;
  return !Number.isNaN(end) && now - end < EXPIRED_WATCH_MS;
}

export function enrolmentTone(status: EnrolmentStatus | null | undefined): Tone {
  if (status === 'CONFIRMED' || status === 'COMPLETED') return 'good';
  if (status === 'CANCELLED' || status === 'REFUNDED') return 'bad';
  return 'neutral';
}

export function sectionTone(status: SectionStatus | undefined): Tone {
  if (status === 'MIN_REACHED' || status === 'FULL' || status === 'RUNNING' || status === 'COMPLETED') return 'good';
  return status === 'CANCELLED' ? 'bad' : 'neutral';
}

export function sessionTone(status: SessionStatus | undefined): Tone {
  if (status === 'COMPLETED') return 'good';
  return status === 'TUTOR_ABSENT' || status === 'CANCELLED' ? 'bad' : 'neutral';
}

export type SessionJoinState = 'open' | 'later' | 'closed';

/**
 * Whether Join is on for a session. **The API's `canJoin` wins whenever it is present**: `true` opens, `false` waits (the screen reads
 * the enrolment again as the opening time nears, `sessionsNeedRefresh`, so a stale answer does not stay stale); only an answer without
 * the flag falls back to the clock against `joinOpensAt`. A session that is not scheduled, not paid for by this enrolment, or over
 * never opens.
 */
export function sessionJoinState(session: Pick<GroupSession, 'status' | 'paid' | 'canJoin' | 'joinOpensAt' | 'endsAt'>, now: number): SessionJoinState {
  if (session.status !== 'SCHEDULED' || session.paid === false) return 'closed';
  const end = session.endsAt ? Date.parse(session.endsAt) : Number.NaN;
  if (!Number.isNaN(end) && now >= end) return 'closed';
  if (session.canJoin === true) return 'open';
  if (session.canJoin === false) return 'later';
  const opens = session.joinOpensAt ? Date.parse(session.joinOpensAt) : Number.NaN;
  return !Number.isNaN(opens) && now >= opens ? 'open' : 'later';
}

/** The first session of an enrolment that is still ahead (or running) and paid for by it. */
export const nextSessionOf = (sessions: readonly GroupSession[] | undefined, now: number): GroupSession | undefined =>
  [...(sessions ?? [])]
    .filter((session) => session.status === 'SCHEDULED' && session.paid !== false && (!session.endsAt || Date.parse(session.endsAt) > now))
    .sort((a, b) => Date.parse(a.startsAt ?? '') - Date.parse(b.startsAt ?? ''))[0];

/** How many sessions this enrolment paid for have been taught: `[done, total]`. */
export function sessionProgress(sessions: readonly GroupSession[] | undefined): { done: number; total: number } {
  const paid = (sessions ?? []).filter((session) => session.paid !== false);
  return { done: paid.filter((session) => session.status === 'COMPLETED').length, total: paid.length };
}

/** The enrolment that already holds a place in a weekly time (a live one: held or paid), from a page of the family's own list. */
export const enrolmentInSection = (enrolments: readonly Pick<GroupEnrolment, 'id' | 'sectionId' | 'status'>[] | undefined, sectionId: string): string | undefined =>
  (enrolments ?? []).find((enrolment) => enrolment.sectionId === sectionId && (enrolment.status === 'HELD' || enrolment.status === 'CONFIRMED'))?.id;

/** Whether a session is one this enrolment no longer pays for (refunded or kept after a cancellation). */
export const isRefundedSession = (session: Pick<GroupSession, 'paid' | 'status'>): boolean => session.paid === false || session.status === 'CANCELLED' || session.status === 'TUTOR_ABSENT';

/**
 * Whether an enrolment's screen should read again soon: a session's join window is about to open (or just did) while the answer on
 * the screen still says "not yet", so `canJoin` would otherwise stay stale. The API decides every join again.
 */
export function sessionsNeedRefresh(sessions: readonly GroupSession[] | undefined, now: number): boolean {
  return (sessions ?? []).some((session) => {
    if (session.status !== 'SCHEDULED' || session.paid === false || session.canJoin !== false) return false;
    const opens = session.joinOpensAt ? Date.parse(session.joinOpensAt) : Number.NaN;
    const end = session.endsAt ? Date.parse(session.endsAt) : Number.NaN;
    return !Number.isNaN(opens) && now >= opens - 60_000 && (Number.isNaN(end) || now < end);
  });
}

/** The money of an enrolment that is owed back, approved by finance or returned: one line per refund row, never summed on the phone. */
export type RefundState = 'owed' | 'approved' | 'returned';
export function refundStateOf(status: string | undefined): RefundState | null {
  if (status === 'REQUESTED') return 'owed';
  if (status === 'APPROVED') return 'approved';
  return status === 'RECORDED' ? 'returned' : null;
}

/** The cancel dialog says what would come back only when the API sent a figure and it is more than nothing. */
export const refundIfCancelled = (enrolment: Pick<GroupEnrolment, 'capabilities'>): number | undefined => {
  const minor = enrolment.capabilities?.refundIfCancelledNowMinor;
  return minor !== undefined && minor > 0 ? minor : undefined;
};

/**
 * Every reason code a cancelled place can carry: the lessons' list plus the two a group class adds (the platform's own: a weekly
 * time below its minimum at the deadline, a tutor who no longer meets the checks for children). A code the app does not know is
 * "another reason", never a raw code.
 */
export const GROUP_CANCEL_CODES = [...CANCEL_CODES, 'MIN_NOT_REACHED', 'TUTOR_CHECKS_CHANGED'] as const;
export type GroupCancelCode = (typeof GROUP_CANCEL_CODES)[number];
export const knownGroupCancelCode = (code: string | undefined): GroupCancelCode => ((GROUP_CANCEL_CODES as readonly string[]).includes(code ?? '') ? (code as GroupCancelCode) : 'OTHER');

// --- join problems ---------------------------------------------------------------------------------------------------------------------------

export type GroupJoinProblem = 'notOpen' | 'closed' | 'notJoinable' | 'unavailable' | 'rateLimited' | 'other';

/** How a refused join reads (the sentence itself is the API's). */
export function groupJoinProblemOf(error: unknown): GroupJoinProblem {
  if (!(error instanceof ApiRequestError)) return 'other';
  if (error.status === 429) return 'rateLimited';
  if (hasProblemCode(error, 'classroom.join_not_open')) return 'notOpen';
  if (hasProblemCode(error, 'classroom.join_closed')) return 'closed';
  if (hasProblemCode(error, 'tutoring.not_joinable')) return 'notJoinable';
  if (hasProblemCode(error, 'classroom.unavailable') || error.status === 503) return 'unavailable';
  return 'other';
}

/** The upload target of a class's picture: purpose GROUP_CLASS in the tutor's own USER context (the API refuses one without it). Null until the person's id is known. */
export const classImageTarget = (userId: string | undefined): { purpose: 'GROUP_CLASS'; context: { type: 'USER'; id: string } } | null => (isUuid(userId) ? { purpose: 'GROUP_CLASS', context: { type: 'USER', id: userId } } : null);

// --- the tutor's class form ---------------------------------------------------------------------------------------------------------------------------

export const CLASS_LIMITS = { titleMin: 3, titleMax: 80, descriptionMax: 2000, learnersMax: 50 } as const;

export type Audience = 'ADULTS' | 'CHILDREN';

export interface ClassDraft {
  title: string;
  description: string;
  subjectId: string;
  mediaFormat: MediaFormat;
  /** M47d: ONLINE (a classroom, paid through the platform) or HOME (at a place, no money through the platform). Fixed once the class exists. */
  delivery: 'ONLINE' | 'HOME';
  /** A HOME class's area (an administrative area one of the tutor's home services covers); empty for an online class. */
  areaId: string;
  audience: Audience;
  /** The children's age groups chosen (used only while the audience is children). */
  childGroups: AgeGroup[];
  /** Price of one session per learner, as typed ("12.50"). */
  price: string;
  minutes: string;
  minLearners: string;
  maxLearners: string;
  /** An uploaded class image (a media id, purpose GROUP_CLASS); empty for none. */
  imageMediaId: string;
}

export const EMPTY_CLASS: ClassDraft = {
  title: '',
  description: '',
  subjectId: '',
  mediaFormat: 'VIDEO',
  delivery: 'ONLINE',
  areaId: '',
  audience: 'CHILDREN',
  childGroups: [],
  price: '',
  minutes: '',
  minLearners: '2',
  maxLearners: '8',
  imageMediaId: '',
};

/** The age groups a draft sends (D64): exactly ADULT, or children's groups only, in the API's order. */
export function audienceGroups(draft: Pick<ClassDraft, 'audience' | 'childGroups'>): AgeGroup[] {
  if (draft.audience === 'ADULTS') return ['ADULT'];
  return CHILD_AGE_GROUPS.filter((group) => draft.childGroups.includes(group));
}

/** The form of an existing class (a price shown as the number a person types). */
export function draftOfClass(mine: ClassMine, currency: string | undefined, digits: number): ClassDraft {
  const groups = mine.ageGroups ?? [];
  const adults = ageKind(groups) === 'adults';
  return {
    title: mine.title ?? '',
    description: mine.description ?? '',
    subjectId: mine.subjectId ?? '',
    mediaFormat: mine.mediaFormat ?? 'VIDEO',
    delivery: mine.deliveryMode === 'HOME' ? 'HOME' : 'ONLINE',
    areaId: mine.area?.id ?? '',
    audience: adults ? 'ADULTS' : 'CHILDREN',
    childGroups: adults ? [] : groups.filter((group) => group !== 'ADULT'),
    price: mine.pricePerSessionMinor !== undefined ? (currency ? minorToDecimalText(mine.pricePerSessionMinor, currency, { [currency]: digits }) : String(mine.pricePerSessionMinor)) : '',
    minutes: mine.sessionMinutes !== undefined ? String(mine.sessionMinutes) : '',
    minLearners: mine.minLearners !== undefined ? String(mine.minLearners) : '',
    maxLearners: mine.maxLearners !== undefined ? String(mine.maxLearners) : '',
    imageMediaId: mine.imageMediaId ?? '',
  };
}

export type ClassProblem =
  | 'titleShort'
  | 'titleLong'
  | 'descriptionRequired'
  | 'descriptionLong'
  | 'subjectRequired'
  | 'ageGroupsRequired'
  | 'priceInvalid'
  | 'areaRequired'
  | 'minutesRequired'
  | 'learnersInvalid'
  | 'learnersOrder';

/** Every problem a draft has before it is sent (the API checks again and its own sentence is shown for the rest, with the price floor beside the price). */
export function classProblems(draft: ClassDraft, digits: number | undefined, durations: readonly number[] | undefined): ClassProblem[] {
  const problems: ClassProblem[] = [];
  const title = [...draft.title.trim()].length;
  if (title < CLASS_LIMITS.titleMin) problems.push('titleShort');
  else if (title > CLASS_LIMITS.titleMax) problems.push('titleLong');
  const description = [...draft.description.trim()].length;
  if (description === 0) problems.push('descriptionRequired');
  else if (description > CLASS_LIMITS.descriptionMax) problems.push('descriptionLong');
  if (!isUuid(draft.subjectId)) problems.push('subjectRequired');
  // D64: a class is for adults, or for at least one children's age group; never both, never none.
  if (audienceGroups(draft).length === 0) problems.push('ageGroupsRequired');
  const price = digits === undefined ? null : parseAmount(draft.price, digits);
  if (draft.delivery === 'HOME') {
    // M47d: a home class needs an area; its price is optional (informative) and is checked only when typed
    if (!isUuid(draft.areaId)) problems.push('areaRequired');
    if (draft.price.trim() && (price === null || price <= 0)) problems.push('priceInvalid');
  } else if (price === null || price <= 0) problems.push('priceInvalid');
  const minutes = Number(draft.minutes);
  if (!/^\d+$/.test(draft.minutes) || (durations && durations.length > 0 && !durations.includes(minutes))) problems.push('minutesRequired');
  const min = Number(draft.minLearners);
  const max = Number(draft.maxLearners);
  if (!/^\d+$/.test(draft.minLearners) || !/^\d+$/.test(draft.maxLearners) || min < 1 || max < 1 || max > CLASS_LIMITS.learnersMax) problems.push('learnersInvalid');
  else if (min > max) problems.push('learnersOrder');
  return problems;
}

/** The body that creates a class (valid drafts only: `classProblems` is empty). */
export function toClassCreate(draft: ClassDraft, digits: number): ClassCreate {
  const home = draft.delivery === 'HOME';
  const price = draft.price.trim() ? parseAmount(draft.price, digits) : null;
  return {
    title: draft.title.trim(),
    description: draft.description.trim(),
    subjectId: draft.subjectId,
    // A class at a place has an area and no classroom format; its price is optional and only informative.
    ...(home ? { deliveryMode: 'HOME' as const, areaId: draft.areaId } : { mediaFormat: draft.mediaFormat }),
    ageGroups: audienceGroups(draft),
    ...(home ? (price !== null && price > 0 ? { pricePerSessionMinor: price } : {}) : { pricePerSessionMinor: price ?? 0 }),
    sessionMinutes: Number(draft.minutes),
    minLearners: Number(draft.minLearners),
    maxLearners: Number(draft.maxLearners),
    ...(draft.imageMediaId ? { imageMediaId: draft.imageMediaId } : {}),
  };
}

/** The body that changes a class: only what differs from the class as it is (an unchanged form sends nothing: null). */
export function toClassUpdate(draft: ClassDraft, mine: ClassMine, digits: number): ClassUpdate | null {
  const body: ClassUpdate = {};
  if (draft.title.trim() !== (mine.title ?? '')) body.title = draft.title.trim();
  if (draft.description.trim() !== (mine.description ?? '')) body.description = draft.description.trim();
  if (draft.subjectId !== (mine.subjectId ?? '')) body.subjectId = draft.subjectId;
  const home = mine.deliveryMode === 'HOME';
  // A class at a place has no classroom format; its area may change and its informative price may be taken away.
  if (!home && draft.mediaFormat !== mine.mediaFormat) body.mediaFormat = draft.mediaFormat;
  if (home && draft.areaId && draft.areaId !== (mine.area?.id ?? '')) body.areaId = draft.areaId;
  const groups = audienceGroups(draft);
  const before = mine.ageGroups ?? [];
  if (groups.length !== before.length || groups.some((group) => !before.includes(group))) body.ageGroups = groups;
  const price = draft.price.trim() ? parseAmount(draft.price, digits) : null;
  if (price !== null && price !== mine.pricePerSessionMinor) body.pricePerSessionMinor = price;
  if (home && !draft.price.trim() && mine.pricePerSessionMinor !== undefined) body.removePrice = true;
  if (Number(draft.minutes) !== mine.sessionMinutes) body.sessionMinutes = Number(draft.minutes);
  if (Number(draft.minLearners) !== mine.minLearners) body.minLearners = Number(draft.minLearners);
  if (Number(draft.maxLearners) !== mine.maxLearners) body.maxLearners = Number(draft.maxLearners);
  if (draft.imageMediaId && draft.imageMediaId !== (mine.imageMediaId ?? '')) body.imageMediaId = draft.imageMediaId;
  if (!draft.imageMediaId && mine.imageMediaId) body.removeImage = true;
  return Object.keys(body).length === 0 ? null : body;
}

/** Whether a change of this update sends the class back to the review (the words or the picture). */
export const returnsToReview = (update: ClassUpdate | null): boolean => !!update && (update.title !== undefined || update.description !== undefined || update.imageMediaId !== undefined || update.removeImage === true);

/** What the tutor may do with a class by its status (the API refuses the rest with 409). */
export function classActions(status: ClassMine['status']): { edit: boolean; submit: boolean; archive: boolean; addSection: boolean } {
  return { edit: status !== 'ARCHIVED', submit: status === 'DRAFT', archive: status !== 'ARCHIVED', addSection: status !== 'ARCHIVED' };
}

// --- the tutor's weekly-time form --------------------------------------------------------------------------------------------------------------------

export const SESSIONS_MAX = 52;

export interface SectionDraft {
  /** The first class's civil date ("2026-12-15"); its weekday is the weekly day. */
  firstSessionOn: string;
  /** "16:00". */
  startTime: string;
  sessionCount: string;
  /** Optional: the last day and time to enrol, in the same zone; empty for the API's default (a day before the first class). */
  deadlineDate: string;
  deadlineTime: string;
}

export const emptySection = (firstDay: string): SectionDraft => ({ firstSessionOn: firstDay, startTime: '', sessionCount: '4', deadlineDate: '', deadlineTime: '' });

export type SectionProblem = 'timeRequired' | 'timeInvalid' | 'datePast' | 'countInvalid' | 'deadlineIncomplete' | 'deadlineInvalid' | 'deadlinePast' | 'deadlineAfterFirst';

/** The ISO weekday of a civil date (1 = Monday); independent of any zone. */
export function isoDayOfDate(day: string): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day);
  if (!m) return null;
  const date = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3])));
  if (date.toISOString().slice(0, 10) !== day) return null;
  const weekday = date.getUTCDay();
  return weekday === 0 ? 7 : weekday;
}

const instantOfWall = (date: string, time: string, zone: string): Date | null => rowInstant({ date, time, minutes: null }, zone);

/** `today` is the tutor's civil date and `now` the clock (passed in, so the rule is testable). */
export function sectionProblems(draft: SectionDraft, zone: string, today: string, now: number): SectionProblem[] {
  const problems: SectionProblem[] = [];
  const startMinutes = minutesOf(draft.startTime);
  if (!draft.startTime) problems.push('timeRequired');
  else if (startMinutes === null || instantOfWall(draft.firstSessionOn, draft.startTime, zone) === null) problems.push('timeInvalid');
  if (isoDayOfDate(draft.firstSessionOn) === null || draft.firstSessionOn < today) problems.push('datePast');
  const count = Number(draft.sessionCount);
  if (!/^\d+$/.test(draft.sessionCount) || count < 1 || count > SESSIONS_MAX) problems.push('countInvalid');
  if (draft.deadlineDate || draft.deadlineTime) {
    if (!draft.deadlineDate || !draft.deadlineTime) problems.push('deadlineIncomplete');
    else {
      const deadline = instantOfWall(draft.deadlineDate, draft.deadlineTime, zone);
      if (!deadline) problems.push('deadlineInvalid');
      else if (deadline.getTime() <= now) problems.push('deadlinePast');
      else {
        const first = draft.startTime ? instantOfWall(draft.firstSessionOn, draft.startTime, zone) : null;
        if (first && deadline.getTime() > first.getTime()) problems.push('deadlineAfterFirst');
      }
    }
  }
  return problems;
}

/** The body that creates a weekly time: the weekday follows the first date, the zone is sent explicitly, the deadline is an instant. */
export function toSectionCreate(draft: SectionDraft, zone: string): SectionCreate {
  const deadline = draft.deadlineDate && draft.deadlineTime ? instantOfWall(draft.deadlineDate, draft.deadlineTime, zone) : null;
  return {
    dayOfWeek: isoDayOfDate(draft.firstSessionOn) ?? 1,
    startTime: draft.startTime,
    firstSessionOn: draft.firstSessionOn,
    sessionCount: Number(draft.sessionCount),
    timeZone: zone,
    ...(deadline ? { enrolmentDeadline: deadline.toISOString() } : {}),
  };
}

/** The instant of a deadline moved to a later wall-clock time in the zone; null when it does not exist. */
export const movedDeadline = (date: string, time: string, zone: string): string | null => {
  const instant = date && time ? instantOfWall(date, time, zone) : null;
  return instant ? instant.toISOString() : null;
};

/** The wall-clock parts of a deadline in a zone (to start the "move the deadline" form from); empty when there is none. */
export function deadlineParts(deadline: string | undefined, zone: string): { date: string; time: string } {
  const ms = deadline ? Date.parse(deadline) : Number.NaN;
  if (Number.isNaN(ms)) return { date: '', time: '' };
  const parts = zonedParts(ms, zone);
  return { date: parts.date, time: `${String(Math.floor(parts.minutes / 60)).padStart(2, '0')}:${String(parts.minutes % 60).padStart(2, '0')}` };
}

/** A DRAFT weekly time as a form (its own zone's wall clock). */
export function draftOfSection(section: Pick<SectionMine, 'firstSessionOn' | 'startTime' | 'sessionCount' | 'enrolmentDeadline'>, zone: string, firstDay: string): SectionDraft {
  const deadline = deadlineParts(section.enrolmentDeadline, zone);
  return {
    firstSessionOn: section.firstSessionOn ?? firstDay,
    startTime: (section.startTime ?? '').slice(0, 5),
    sessionCount: section.sessionCount !== undefined ? String(section.sessionCount) : '4',
    deadlineDate: deadline.date,
    deadlineTime: deadline.time,
  };
}

/** What the tutor may do with a weekly time (the API's own flags win where it sends them). */
export function sectionActions(section: Pick<SectionMine, 'status' | 'canCancel' | 'deadlineMovable'>): { publish: boolean; moveDeadline: boolean; cancel: boolean } {
  return { publish: section.status === 'DRAFT', moveDeadline: section.deadlineMovable === true && section.status !== 'DRAFT', cancel: section.canCancel === true };
}

/** The roster's seats: paid places and held ones (a held place has not paid yet). */
export function rosterCounts(roster: readonly { status?: EnrolmentStatus | undefined }[] | undefined): { paid: number; held: number } {
  const list = roster ?? [];
  return { paid: list.filter((entry) => entry.status === 'CONFIRMED' || entry.status === 'COMPLETED').length, held: list.filter((entry) => entry.status === 'HELD').length };
}

/** Whether a roster entry attended a session (by the session's number). */
export const attended = (entry: { attendedSessions?: number[] | undefined }, seq: number | undefined): boolean => seq !== undefined && (entry.attendedSessions ?? []).includes(seq);

/** The tutor's own sessions: Start is on from the API's `canJoin` (never from a role). */
export const mayStart = (session: { status?: SessionStatus | undefined; canJoin?: boolean | undefined }): boolean => session.status === 'SCHEDULED' && session.canJoin === true;

/** Whether a tutor's weekly time screen should read again soon: a session's window is about to open and the answer still says "not yet". */
export function sectionNeedsRefresh(sessions: readonly { status?: SessionStatus | undefined; canJoin?: boolean | undefined; joinOpensAt?: string | undefined; endsAt?: string | undefined }[] | undefined, now: number): boolean {
  return (sessions ?? []).some((session) => {
    if (session.status !== 'SCHEDULED' || session.canJoin !== false) return false;
    const opens = session.joinOpensAt ? Date.parse(session.joinOpensAt) : Number.NaN;
    const end = session.endsAt ? Date.parse(session.endsAt) : Number.NaN;
    return !Number.isNaN(opens) && now >= opens - 60_000 && (Number.isNaN(end) || now < end);
  });
}

/** The group classes' API is off for this person's country: a 403 `tutoring.group_classes_disabled` (the screens then say so, and no screen asks again soon). */
export const isGroupsDisabled = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 403 && error.problem?.code === 'tutoring.group_classes_disabled';

const GROUP_REFERENCE = /^GRP-[A-Z0-9]{4}-[A-Z0-9]{4}$/;

/** The short readable code of an enrolment (`GRP-XXXX-XXXX`) when the API sent one in that shape, else nothing (a code of another shape is never shown or shared). */
export const groupReferenceOf = (reference: string | undefined): string => (reference && GROUP_REFERENCE.test(reference) ? reference : '');

/** Whether a receipt link is offered: the place was paid for at some point (a hold that ran out never was). The API answers 404 `tutoring.receipt_not_found` otherwise. */
export const hasGroupReceipt = (status: string | undefined): boolean => status === 'CONFIRMED' || status === 'COMPLETED' || status === 'CANCELLED' || status === 'REFUNDED';

/** A 404 is "nothing here". */
export const isGone = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 404;

/**
 * M47c: where the family's report of a held class stands, from the API's own `dispute` of the session (never the note, which the API
 * never sends back). Whether a report may be made is the API's `canDispute`, never computed on the phone.
 */
export type GroupDisputeState = 'none' | 'open' | 'completed' | 'refunded';

export function groupDisputeState(session: Pick<GroupSession, 'dispute'>): GroupDisputeState {
  const d = session.dispute;
  if (!d) return 'none';
  if (d.status !== 'DECIDED') return 'open';
  return d.outcome === 'REFUNDED' ? 'refunded' : 'completed';
}
