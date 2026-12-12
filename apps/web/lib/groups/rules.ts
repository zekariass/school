/**
 * Pure rules of group classes (M47w): the addresses (ids only, never a name), who a class is for (D64: adults or children, never
 * both), how a weekly time is described, how a refused hold is read, what an enrolment's status allows, and the tutor's forms.
 * The API decides everything (who may enrol, pay, join, cancel); this file only turns what it answered into what to show.
 * Nothing here touches storage, an address or a log.
 */
import { ApiRequestError } from "@/lib/api-error";
import { hasProblemCode } from "@/lib/console/errors";
import { parseMoney } from "@/lib/fees/money";
import { isUuid } from "@/lib/feed/ids";
import { instantToLocal, localToInstant } from "@/lib/feed/schedule";
import { QUERY_MAX, QUERY_MIN, EMPTY_FILTERS, filterProblems, type FilterProblems } from "@/lib/tutor-directory/view";
import type { Tone } from "@/lib/tutors/view";
import type { Learner } from "@/lib/tutoring/types";
import { dayIn } from "@/lib/tutoring/week";
import type { GroupSearchParams } from "./queries";
import {
  CHILD_AGE_GROUPS,
  type AgeBand,
  type AgeGroup,
  type ClassCreate,
  type ClassMine,
  type ClassUpdate,
  type EnrolmentStatus,
  type GroupEnrolment,
  type GroupSession,
  type MediaFormat,
  type SectionCreate,
  type SectionMine,
  type SectionStatus,
  type SessionStatus,
  type WeeklyTime,
} from "./types";

// --- addresses (ids only) ------------------------------------------------------------------------------------------------

export const GROUP_LIST_HREF = "/tutoring/group-classes";
export const groupClassHref = (classId: string) => `/tutoring/group-classes/${classId}`;
/** The confirm page: the class in the path, the chosen weekly time in the query. Two ids, nothing else. */
export const enrolHref = (classId: string, sectionId: string) => `/tutoring/group-classes/${classId}/enrol?section=${sectionId}`;
export const enrolmentHref = (enrolmentId: string) => `/tutoring/group-enrolments/${enrolmentId}`;
export const ENROLMENTS_HREF = "/tutoring/group-enrolments";
export const tutorSectionHref = (sectionId: string) => `/tutor/group-sections/${sectionId}`;
export const TUTOR_GROUPS_HREF = "/tutor/group-classes";
export const opsSectionHref = (sectionId: string) => `/platform/tutoring/groups/${sectionId}`;

/** The confirm page's address read back: null for anything that is not two ids. */
export function parseEnrolLink(input: { classId: string | undefined; section: string | null | undefined }): { classId: string; sectionId: string } | null {
  const { classId, section } = input;
  return isUuid(classId) && isUuid(section) ? { classId, sectionId: section } : null;
}

export interface PathAndQuery {
  pathname: string;
  query?: Record<string, string>;
}

/**
 * The classroom of one group session: the same page as a lesson's classroom (`/tutoring/classroom/{id}`, so its CSP and camera and
 * microphone policy apply) with `group=1`. The tutor's link carries `host=1`, the observer's `watch=1`.
 */
export function groupClassroomLink(sessionId: string, seat: "family" | "tutor" | "watch"): PathAndQuery {
  const query: Record<string, string> = { group: "1" };
  if (seat === "tutor") query.host = "1";
  if (seat === "watch") query.watch = "1";
  return { pathname: `/tutoring/classroom/${sessionId}`, query };
}

/** Where a person goes after a group classroom: the tutor to the Group classes tab, the family to their group classes (a whole document load, like every classroom exit). */
export function backAfterGroupRoom(host: boolean): PathAndQuery {
  return host ? { pathname: TUTOR_GROUPS_HREF } : { pathname: ENROLMENTS_HREF };
}

// --- who a class is for (D64) ------------------------------------------------------------------------------------------------

export type AgeKind = "adults" | "children" | "mixed" | "none";

/** A class is for adults (exactly ADULT) or for children (children's groups only); anything else is not a valid class. */
export function ageKind(groups: readonly AgeGroup[] | undefined): AgeKind {
  const list = groups ?? [];
  if (list.length === 0) return "none";
  const adult = list.includes("ADULT");
  if (adult && list.every((g) => g === "ADULT")) return "adults";
  return adult ? "mixed" : "children";
}

/**
 * Whether a learner fits a class by age: a child (`minor`) takes part in a children's class, an adult in an adult one. A class
 * the API sends without a valid age rule is left to the API (it refuses an unfit learner with 422 `tutoring.learner_not_eligible`),
 * as is the tutor's check for teaching children, which the client cannot see.
 */
export function learnerFits(learner: Pick<Learner, "minor">, groups: readonly AgeGroup[] | undefined): boolean {
  const kind = ageKind(groups);
  if (kind === "adults") return learner.minor !== true;
  if (kind === "children") return learner.minor === true;
  return true;
}

export type MismatchReason = "adultInChildrenClass" | "childInAdultClass";

/** The learners the class takes and the ones it does not (with why), in the order the API sent them. */
export function splitLearners<L extends Pick<Learner, "minor">>(learners: readonly L[], groups: readonly AgeGroup[] | undefined): { eligible: L[]; ineligible: { learner: L; reason: MismatchReason }[] } {
  const eligible: L[] = [];
  const ineligible: { learner: L; reason: MismatchReason }[] = [];
  for (const learner of learners) {
    if (learnerFits(learner, groups)) eligible.push(learner);
    else ineligible.push({ learner, reason: learner.minor === true ? "childInAdultClass" : "adultInChildrenClass" });
  }
  return { eligible, ineligible };
}

/** The learner chosen when the page opens: the only eligible one, else none (the adult picks; a child is never chosen for them). */
export function defaultEligibleId(eligible: readonly Pick<Learner, "id">[]): string {
  return eligible.length === 1 ? (eligible[0]?.id ?? "") : "";
}

// --- weekly times ------------------------------------------------------------------------------------------------------------

/** The ISO weekday (1 = Monday) of an instant in a zone: the weekday a family sees the first session on. */
export function isoDayIn(instant: string, zone: string): number {
  const [y, m, d] = dayIn(instant, zone).split("-").map(Number) as [number, number, number];
  const weekday = new Date(Date.UTC(y, m - 1, d)).getUTCDay();
  return weekday === 0 ? 7 : weekday;
}

/** Soonest first session first (the API already orders them; this keeps a changed order from reordering the page). */
export function soonestFirst(times: readonly WeeklyTime[] | undefined): WeeklyTime[] {
  return [...(times ?? [])].sort((a, b) => Date.parse(a.firstSessionAt ?? "") - Date.parse(b.firstSessionAt ?? ""));
}

export const TIMES_SHOWN = 3;

/** The first few times and how many more "See more times" reveals. */
export function splitTimes(times: readonly WeeklyTime[], showAll: boolean): { shown: WeeklyTime[]; hidden: number } {
  if (showAll || times.length <= TIMES_SHOWN) return { shown: [...times], hidden: 0 };
  return { shown: times.slice(0, TIMES_SHOWN), hidden: times.length - TIMES_SHOWN };
}

/** The total of a weekly time: the API's own figure, else the price of a session times the sessions. */
export function totalOf(time: Pick<WeeklyTime, "totalMinor" | "pricePerSessionMinor" | "sessionCount">): number | undefined {
  if (time.totalMinor !== undefined) return time.totalMinor;
  return time.pricePerSessionMinor !== undefined && time.sessionCount !== undefined ? time.pricePerSessionMinor * time.sessionCount : undefined;
}

/** The price of a session a card or the page's heading shows: the soonest time's copied price, else the class's. */
export function shownPrice(times: readonly WeeklyTime[] | undefined, classPrice: number | undefined): number | undefined {
  return soonestFirst(times)[0]?.pricePerSessionMinor ?? classPrice;
}

export const isFullTime = (time: Pick<WeeklyTime, "seatsLeft">): boolean => (time.seatsLeft ?? 0) <= 0;

/** The weekly time of an enrolment by its id (the confirm page's `section` parameter), if the class still offers it. */
export function timeById(times: readonly WeeklyTime[] | undefined, sectionId: string): WeeklyTime | undefined {
  return (times ?? []).find((time) => time.id === sectionId);
}

// --- the search form ----------------------------------------------------------------------------------------------------------

export interface GroupFilterDraft {
  q: string;
  subjectId: string;
  levelId: string;
  ageGroup: AgeGroup | "";
  mediaFormat: MediaFormat | "";
  /** M47d: only online classes, or only classes at a place (empty: both). */
  delivery: "ONLINE" | "HOME" | "";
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
  q: "",
  subjectId: "",
  levelId: "",
  ageGroup: "",
  mediaFormat: "",
  delivery: "",
  minPrice: "",
  maxPrice: "",
  day: "",
  timeFrom: "",
  timeTo: "",
  seatsAvailable: false,
  tutorId: "",
  tutorName: "",
};

/** The same checks as the tutor search: words of 2 to 80 characters, a price range, a time window with both ends. */
export function groupFilterProblems(draft: GroupFilterDraft, currency: string | undefined): FilterProblems {
  return filterProblems({ ...EMPTY_FILTERS, q: draft.q, minPrice: draft.minPrice, maxPrice: draft.maxPrice, timeFrom: draft.timeFrom, timeTo: draft.timeTo }, currency);
}

export { QUERY_MAX, QUERY_MIN };

/** The number of filters other than the words that are set. */
export function activeGroupFilters(draft: GroupFilterDraft): number {
  return Object.entries(draft).filter(([key, value]) => key !== "q" && key !== "tutorName" && value !== "" && value !== false).length;
}

/** What is sent: only what was chosen. Amounts need the country's currency (minor units); a price filter without one is left out. */
export function toGroupParams(draft: GroupFilterDraft, currency: string | undefined): GroupSearchParams {
  const params: GroupSearchParams = {};
  const q = draft.q.trim();
  if (q) params.q = q;
  if (isUuid(draft.subjectId)) params.subjectId = draft.subjectId;
  if (isUuid(draft.levelId)) params.levelId = draft.levelId;
  if (draft.ageGroup) params.ageGroup = draft.ageGroup;
  if (draft.mediaFormat) params.mediaFormat = draft.mediaFormat;
  if (draft.delivery) params.deliveryMode = draft.delivery;
  if (isUuid(draft.tutorId)) params.tutorId = draft.tutorId;
  if (currency) {
    const min = draft.minPrice.trim() ? parseMoney(draft.minPrice, currency) : null;
    const max = draft.maxPrice.trim() ? parseMoney(draft.maxPrice, currency) : null;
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

// --- how a refused hold is read --------------------------------------------------------------------------------------------------

export type GroupHoldProblem = "notice" | "sectionFull" | "closed" | "alreadyEnrolled" | "learnerBusy" | "tooManyHolds" | "notEligible" | "paymentsDisabled" | "gone" | "learnerGone" | "rateLimited" | "other";

/** What a refused hold means for the page. Full, closed and gone send the family back to the times; the sentence itself is the API's. */
export function groupHoldProblemOf(error: unknown): GroupHoldProblem {
  if (!(error instanceof ApiRequestError)) return "other";
  if (error.status === 429) return "rateLimited";
  if (hasProblemCode(error, "tutoring.family_notice_required")) return "notice";
  if (hasProblemCode(error, "tutoring.section_full")) return "sectionFull";
  if (hasProblemCode(error, "tutoring.enrolment_closed")) return "closed";
  if (hasProblemCode(error, "tutoring.already_enrolled")) return "alreadyEnrolled";
  if (hasProblemCode(error, "tutoring.learner_busy")) return "learnerBusy";
  if (hasProblemCode(error, "tutoring.too_many_holds")) return "tooManyHolds";
  if (hasProblemCode(error, "tutoring.learner_not_eligible")) return "notEligible";
  if (hasProblemCode(error, "tutoring.payments_disabled")) return "paymentsDisabled";
  if (hasProblemCode(error, "tutoring.group_section_not_found")) return "gone";
  if (hasProblemCode(error, "tutoring.learner_not_found")) return "learnerGone";
  return "other";
}

/** A full, closed or vanished time is a reason to look at the times again (they are read again). */
export const groupSendsBackToTimes = (problem: GroupHoldProblem): boolean => problem === "sectionFull" || problem === "closed" || problem === "gone";

// --- an enrolment -------------------------------------------------------------------------------------------------------------

export type GroupPayStep = "pay" | "checking" | "expired" | "paid" | "over";

/**
 * Which step an enrolment is on from what the API says: a HELD one with `canPay` and time left is the pay step, one with time left
 * but `canPay` false is being checked (a payment started); EXPIRED, or a hold whose time ran out, is expired (start again); a paid
 * one is paid; the rest are over.
 */
export function groupPayStepOf(enrolment: Pick<GroupEnrolment, "status" | "holdExpiresAt" | "capabilities">, now: number): GroupPayStep {
  const status = enrolment.status;
  if (status === "EXPIRED") return "expired";
  if (status === "HELD") {
    const end = enrolment.holdExpiresAt ? Date.parse(enrolment.holdExpiresAt) : Number.NaN;
    if (Number.isNaN(end) || end - now <= 0) return "expired";
    // A hold that is still running but cannot be paid: a payment for it has started and the API is waiting for the provider.
    return enrolment.capabilities?.canPay === false ? "checking" : "pay";
  }
  if (status === "CONFIRMED" || status === "COMPLETED") return "paid";
  return "over";
}

export const knownEnrolmentStatus = (status: string | undefined): EnrolmentStatus =>
  (["HELD", "EXPIRED", "CONFIRMED", "COMPLETED", "CANCELLED", "REFUNDED"].includes(status ?? "") ? (status as EnrolmentStatus) : "HELD");

export function enrolmentTone(status: EnrolmentStatus | undefined): Tone {
  switch (status) {
    case "CONFIRMED":
    case "COMPLETED":
      return "good";
    case "CANCELLED":
    case "REFUNDED":
      return "bad";
    default:
      return "neutral";
  }
}

export const knownSectionStatus = (status: string | undefined): SectionStatus =>
  (["DRAFT", "OPEN", "MIN_REACHED", "FULL", "RUNNING", "COMPLETED", "CANCELLED"].includes(status ?? "") ? (status as SectionStatus) : "DRAFT");

export function sectionTone(status: SectionStatus | undefined): Tone {
  switch (status) {
    case "MIN_REACHED":
    case "FULL":
    case "RUNNING":
    case "COMPLETED":
      return "good";
    case "CANCELLED":
      return "bad";
    default:
      return "neutral";
  }
}

export const knownSessionStatus = (status: string | undefined): SessionStatus =>
  (["SCHEDULED", "COMPLETED", "TUTOR_ABSENT", "CANCELLED"].includes(status ?? "") ? (status as SessionStatus) : "SCHEDULED");

export function sessionTone(status: SessionStatus | undefined): Tone {
  switch (status) {
    case "COMPLETED":
      return "good";
    case "TUTOR_ABSENT":
    case "CANCELLED":
      return "bad";
    default:
      return "neutral";
  }
}

export type SessionJoinState = "open" | "later" | "closed";

/**
 * Whether Join is on for a session. The API's `canJoin` wins whenever it is present: `true` opens, `false` waits (the page reads the
 * enrolment again as the opening time nears, `sessionsNeedRefresh`, so a stale answer does not stay stale); only an answer without
 * the flag falls back to the clock against `joinOpensAt`. A session that is not scheduled, not paid for by this enrolment, or over,
 * never opens.
 */
export function sessionJoinState(session: Pick<GroupSession, "status" | "paid" | "canJoin" | "joinOpensAt" | "endsAt">, now: number): SessionJoinState {
  if (session.status !== "SCHEDULED" || session.paid === false) return "closed";
  const end = session.endsAt ? Date.parse(session.endsAt) : Number.NaN;
  if (!Number.isNaN(end) && now >= end) return "closed";
  if (session.canJoin === true) return "open";
  if (session.canJoin === false) return "later";
  const opens = session.joinOpensAt ? Date.parse(session.joinOpensAt) : Number.NaN;
  return !Number.isNaN(opens) && now >= opens ? "open" : "later";
}

/** The first session of an enrolment that is still ahead (or running) and paid for by it. */
export function nextSessionOf(sessions: readonly GroupSession[] | undefined, now: number): GroupSession | undefined {
  return (sessions ?? [])
    .filter((s) => s.status === "SCHEDULED" && s.paid !== false && (!s.endsAt || Date.parse(s.endsAt) > now))
    .sort((a, b) => Date.parse(a.startsAt ?? "") - Date.parse(b.startsAt ?? ""))[0];
}

/** How many sessions this enrolment paid for, held back or settled: `[done, total]` of the sessions it paid. */
export function sessionProgress(sessions: readonly GroupSession[] | undefined): { done: number; total: number } {
  const paid = (sessions ?? []).filter((s) => s.paid !== false);
  return { done: paid.filter((s) => s.status === "COMPLETED").length, total: paid.length };
}

/** The enrolment that already holds a place in a weekly time (a live one: held or paid), from a page of the family's own list. */
export function enrolmentInSection(enrolments: readonly Pick<GroupEnrolment, "id" | "sectionId" | "status">[] | undefined, sectionId: string): string | undefined {
  return (enrolments ?? []).find((e) => e.sectionId === sectionId && (e.status === "HELD" || e.status === "CONFIRMED"))?.id;
}

/** Whether a session is one this enrolment no longer pays for (refunded or kept after a cancellation). */
export const isRefundedSession = (session: Pick<GroupSession, "paid" | "status"> & { refunded?: boolean }): boolean =>
  session.refunded === true || session.paid === false || session.status === "CANCELLED" || session.status === "TUTOR_ABSENT";

/** The sessions of an enrolment that has a first one to show in a list row. */
export const firstSessionOf = (sessions: readonly GroupSession[] | undefined): GroupSession | undefined =>
  [...(sessions ?? [])].sort((a, b) => Date.parse(a.startsAt ?? "") - Date.parse(b.startsAt ?? ""))[0];

// --- the tutor's class form ----------------------------------------------------------------------------------------------------

export const CLASS_LIMITS = { titleMin: 3, titleMax: 80, descriptionMax: 2000, learnersMax: 50 } as const;

export type Audience = "ADULTS" | "CHILDREN";

export interface ClassDraft {
  title: string;
  description: string;
  subjectId: string;
  mediaFormat: MediaFormat;
  /** M47d: ONLINE (a classroom, paid through the platform) or HOME (at a place, no money through the platform). Fixed once the class exists. */
  delivery: "ONLINE" | "HOME";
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
  title: "",
  description: "",
  subjectId: "",
  mediaFormat: "VIDEO",
  delivery: "ONLINE",
  areaId: "",
  audience: "CHILDREN",
  childGroups: [],
  price: "",
  minutes: "",
  minLearners: "2",
  maxLearners: "8",
  imageMediaId: "",
};

/** The age groups a draft sends (D64): exactly ADULT, or children's groups only, in the API's order. */
export function audienceGroups(draft: Pick<ClassDraft, "audience" | "childGroups">): AgeGroup[] {
  if (draft.audience === "ADULTS") return ["ADULT"];
  return CHILD_AGE_GROUPS.filter((group) => draft.childGroups.includes(group));
}

/** The form of an existing class (a price shown as the number a person types). */
export function draftOfClass(mine: ClassMine, priceText: (minor: number) => string): ClassDraft {
  const groups = mine.ageGroups ?? [];
  const adults = ageKind(groups) === "adults";
  return {
    title: mine.title ?? "",
    description: mine.description ?? "",
    subjectId: mine.subjectId ?? "",
    mediaFormat: mine.mediaFormat ?? "VIDEO",
    delivery: mine.deliveryMode === "HOME" ? "HOME" : "ONLINE",
    areaId: mine.area?.id ?? "",
    audience: adults ? "ADULTS" : "CHILDREN",
    childGroups: adults ? [] : groups.filter((g) => g !== "ADULT"),
    price: mine.pricePerSessionMinor !== undefined ? priceText(mine.pricePerSessionMinor) : "",
    minutes: mine.sessionMinutes !== undefined ? String(mine.sessionMinutes) : "",
    minLearners: mine.minLearners !== undefined ? String(mine.minLearners) : "",
    maxLearners: mine.maxLearners !== undefined ? String(mine.maxLearners) : "",
    imageMediaId: mine.imageMediaId ?? "",
  };
}

export type ClassProblem =
  | "titleShort"
  | "titleLong"
  | "descriptionRequired"
  | "descriptionLong"
  | "subjectRequired"
  | "ageGroupsRequired"
  | "priceInvalid"
  | "areaRequired"
  | "minutesRequired"
  | "learnersInvalid"
  | "learnersOrder";

/** Every problem a draft has before it is sent (the API checks again and its own sentence is shown for the rest). */
export function classProblems(draft: ClassDraft, currency: string | undefined, durations: readonly number[] | undefined): ClassProblem[] {
  const problems: ClassProblem[] = [];
  const title = [...draft.title.trim()].length;
  if (title < CLASS_LIMITS.titleMin) problems.push("titleShort");
  else if (title > CLASS_LIMITS.titleMax) problems.push("titleLong");
  const description = [...draft.description.trim()].length;
  if (description === 0) problems.push("descriptionRequired");
  else if (description > CLASS_LIMITS.descriptionMax) problems.push("descriptionLong");
  if (!isUuid(draft.subjectId)) problems.push("subjectRequired");
  // D64: a class is for adults, or for at least one children's age group; never both, never none.
  if (audienceGroups(draft).length === 0) problems.push("ageGroupsRequired");
  const minor = currency && draft.price.trim() ? parseMoney(draft.price, currency) : null;
  if (draft.delivery === "HOME") {
    // M47d: a home class needs an area; its price is optional (informative) and is checked only when typed
    if (!isUuid(draft.areaId)) problems.push("areaRequired");
    if (draft.price.trim() && (minor === null || minor <= 0)) problems.push("priceInvalid");
  } else if (minor === null || minor <= 0) problems.push("priceInvalid");
  const minutes = Number(draft.minutes);
  if (!/^\d+$/.test(draft.minutes) || (durations && durations.length > 0 && !durations.includes(minutes))) problems.push("minutesRequired");
  const min = Number(draft.minLearners);
  const max = Number(draft.maxLearners);
  if (!/^\d+$/.test(draft.minLearners) || !/^\d+$/.test(draft.maxLearners) || min < 1 || max < 1 || max > CLASS_LIMITS.learnersMax) problems.push("learnersInvalid");
  else if (min > max) problems.push("learnersOrder");
  return problems;
}

/** The body that creates a class (valid drafts only: `classProblems` is empty). */
export function toClassCreate(draft: ClassDraft, currency: string): ClassCreate {
  const home = draft.delivery === "HOME";
  const price = draft.price.trim() ? parseMoney(draft.price, currency) : null;
  return {
    title: draft.title.trim(),
    description: draft.description.trim(),
    subjectId: draft.subjectId,
    ...(home ? { deliveryMode: "HOME" as const, areaId: draft.areaId } : { mediaFormat: draft.mediaFormat }),
    ageGroups: audienceGroups(draft),
    ...(home ? (price !== null && price > 0 ? { pricePerSessionMinor: price } : {}) : { pricePerSessionMinor: price ?? 0 }),
    sessionMinutes: Number(draft.minutes),
    minLearners: Number(draft.minLearners),
    maxLearners: Number(draft.maxLearners),
    ...(draft.imageMediaId ? { imageMediaId: draft.imageMediaId } : {}),
  };
}

/** The body that changes a class: only what differs from the class as it is (an unchanged form sends nothing: null). */
export function toClassUpdate(draft: ClassDraft, mine: ClassMine, currency: string): ClassUpdate | null {
  const body: ClassUpdate = {};
  if (draft.title.trim() !== (mine.title ?? "")) body.title = draft.title.trim();
  if (draft.description.trim() !== (mine.description ?? "")) body.description = draft.description.trim();
  if (draft.subjectId !== (mine.subjectId ?? "")) body.subjectId = draft.subjectId;
  const home = mine.deliveryMode === "HOME";
  // M47d: a home class has no classroom format; its area may change and its informative price may be removed
  if (!home && draft.mediaFormat !== mine.mediaFormat) body.mediaFormat = draft.mediaFormat;
  if (home && draft.areaId && draft.areaId !== (mine.area?.id ?? "")) body.areaId = draft.areaId;
  const groups = audienceGroups(draft);
  const before = mine.ageGroups ?? [];
  if (groups.length !== before.length || groups.some((g) => !before.includes(g))) body.ageGroups = groups;
  const minor = draft.price.trim() ? parseMoney(draft.price, currency) : null;
  if (minor !== null && minor !== mine.pricePerSessionMinor) body.pricePerSessionMinor = minor;
  if (home && !draft.price.trim() && mine.pricePerSessionMinor !== undefined) body.removePrice = true;
  if (Number(draft.minutes) !== mine.sessionMinutes) body.sessionMinutes = Number(draft.minutes);
  if (Number(draft.minLearners) !== mine.minLearners) body.minLearners = Number(draft.minLearners);
  if (Number(draft.maxLearners) !== mine.maxLearners) body.maxLearners = Number(draft.maxLearners);
  if (draft.imageMediaId && draft.imageMediaId !== (mine.imageMediaId ?? "")) body.imageMediaId = draft.imageMediaId;
  if (!draft.imageMediaId && mine.imageMediaId) body.removeImage = true;
  return Object.keys(body).length === 0 ? null : body;
}

/** Whether a change of this update sends the class back to the review (the words or the picture). */
export const returnsToReview = (update: ClassUpdate | null): boolean => !!update && (update.title !== undefined || update.description !== undefined || update.imageMediaId !== undefined || update.removeImage === true);

/** What the tutor may do with a class by its status (the API refuses the rest with 409). */
export function classActions(status: ClassMine["status"]): { edit: boolean; submit: boolean; archive: boolean; addSection: boolean } {
  return {
    edit: status !== "ARCHIVED",
    submit: status === "DRAFT",
    archive: status !== "ARCHIVED",
    addSection: status !== "ARCHIVED",
  };
}

// --- the tutor's weekly-time form -----------------------------------------------------------------------------------------------

export const SESSIONS_MAX = 52;

export interface SectionDraft {
  /** The first session's civil date ("2026-12-15"); its weekday is the weekly day. */
  firstSessionOn: string;
  /** "16:00". */
  startTime: string;
  sessionCount: string;
  /** Optional: the last day and time to enrol, in the same zone; empty for the API's default (a day before the first session). */
  deadlineDate: string;
  deadlineTime: string;
}

export const EMPTY_SECTION: SectionDraft = { firstSessionOn: "", startTime: "", sessionCount: "4", deadlineDate: "", deadlineTime: "" };

export type SectionProblem = "dateRequired" | "datePast" | "timeRequired" | "countInvalid" | "deadlineIncomplete" | "deadlineInvalid" | "deadlinePast" | "deadlineAfterFirst";

/** The ISO weekday of a civil date (1 = Monday); independent of any zone. */
export function isoDayOfDate(day: string): number | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day);
  if (!m) return null;
  const date = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3])));
  if (date.toISOString().slice(0, 10) !== day) return null;
  const weekday = date.getUTCDay();
  return weekday === 0 ? 7 : weekday;
}

/** `today` is the tutor's civil date and `now` the clock (passed in, so the rule is testable). */
export function sectionProblems(draft: SectionDraft, zone: string, today: string, now: number): SectionProblem[] {
  const problems: SectionProblem[] = [];
  if (isoDayOfDate(draft.firstSessionOn) === null) problems.push("dateRequired");
  else if (draft.firstSessionOn < today) problems.push("datePast");
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(draft.startTime)) problems.push("timeRequired");
  const count = Number(draft.sessionCount);
  if (!/^\d+$/.test(draft.sessionCount) || count < 1 || count > SESSIONS_MAX) problems.push("countInvalid");
  if (draft.deadlineDate || draft.deadlineTime) {
    if (!draft.deadlineDate || !draft.deadlineTime) problems.push("deadlineIncomplete");
    else {
      const deadline = localToInstant(`${draft.deadlineDate}T${draft.deadlineTime}`, zone);
      if (!deadline) problems.push("deadlineInvalid");
      else if (deadline.getTime() <= now) problems.push("deadlinePast");
      else {
        const first = /^([01]\d|2[0-3]):[0-5]\d$/.test(draft.startTime) ? localToInstant(`${draft.firstSessionOn}T${draft.startTime}`, zone) : null;
        if (first && deadline.getTime() > first.getTime()) problems.push("deadlineAfterFirst");
      }
    }
  }
  return problems;
}

/** The body that creates a weekly time: the weekday follows the first date, the zone is sent explicitly, the deadline is an instant. */
export function toSectionCreate(draft: SectionDraft, zone: string): SectionCreate {
  const deadline = draft.deadlineDate && draft.deadlineTime ? localToInstant(`${draft.deadlineDate}T${draft.deadlineTime}`, zone) : null;
  return {
    dayOfWeek: isoDayOfDate(draft.firstSessionOn) ?? 1,
    startTime: draft.startTime,
    firstSessionOn: draft.firstSessionOn,
    sessionCount: Number(draft.sessionCount),
    timeZone: zone,
    ...(deadline ? { enrolmentDeadline: deadline.toISOString() } : {}),
  };
}

/** The instant of a deadline moved to a later wall-clock time in the section's zone; null when it does not exist. */
export function movedDeadline(date: string, time: string, zone: string): string | null {
  const instant = date && time ? localToInstant(`${date}T${time}`, zone) : null;
  return instant ? instant.toISOString() : null;
}

/** The wall-clock parts of a deadline in a zone, to start the "move the deadline" form from. */
export function deadlineParts(deadline: string | undefined, zone: string): { date: string; time: string } {
  const local = deadline ? instantToLocal(new Date(deadline), zone) : null;
  return local ? { date: local.slice(0, 10), time: local.slice(11, 16) } : { date: "", time: "" };
}

/** What the tutor may do with a weekly time (the API's own flags win where it sends them). */
export function sectionActions(section: Pick<SectionMine, "status" | "canCancel" | "deadlineMovable">): { publish: boolean; edit: boolean; moveDeadline: boolean; cancel: boolean } {
  return {
    publish: section.status === "DRAFT",
    edit: section.status === "DRAFT",
    moveDeadline: section.deadlineMovable === true && section.status !== "DRAFT",
    cancel: section.canCancel === true,
  };
}

/** The roster's seats: paid places and held ones (a held place has not paid yet). */
export function rosterCounts(roster: readonly { status?: EnrolmentStatus }[] | undefined): { paid: number; held: number } {
  const list = roster ?? [];
  return { paid: list.filter((r) => r.status === "CONFIRMED" || r.status === "COMPLETED").length, held: list.filter((r) => r.status === "HELD").length };
}

/** Whether a roster entry attended a session (by the session's number). */
export const attended = (entry: { attendedSessions?: number[] }, seq: number | undefined): boolean => seq !== undefined && (entry.attendedSessions ?? []).includes(seq);

export const knownAgeBand = (band: string | undefined): AgeBand => (["UNDER_6", "AGE_6_TO_9", "AGE_10_TO_12", "AGE_13_TO_15", "AGE_16_TO_17", "MINOR", "ADULT"].includes(band ?? "") ? (band as AgeBand) : "MINOR");

/** The instant of a weekly time's first session (its own date and start time in its own zone); undefined when any part is missing. */
export function firstInstantOf(time: { firstSessionOn?: string | undefined; startTime?: string | undefined; timeZone?: string | undefined }): string | undefined {
  if (!time.firstSessionOn || !time.startTime || !time.timeZone) return undefined;
  const instant = localToInstant(`${time.firstSessionOn}T${time.startTime.slice(0, 5)}`, time.timeZone);
  return instant ? instant.toISOString() : undefined;
}

/** The beginning of an id: a console row names a section by it, never by a name. */
export const shortId = (id: string | undefined): string => (id ? id.slice(0, 8) : "");

/**
 * Whether an enrolment's page should read again soon: a session's join window is about to open (or just did) while the answer on
 * the screen still says "not yet", so `canJoin` would otherwise stay stale until the person reloads. The API decides every join again.
 */
export function sessionsNeedRefresh(sessions: readonly GroupSession[] | undefined, now: number): boolean {
  return (sessions ?? []).some((s) => {
    if (s.status !== "SCHEDULED" || s.paid === false || s.canJoin !== false) return false;
    const opens = s.joinOpensAt ? Date.parse(s.joinOpensAt) : Number.NaN;
    const end = s.endsAt ? Date.parse(s.endsAt) : Number.NaN;
    return !Number.isNaN(opens) && now >= opens - 60_000 && (Number.isNaN(end) || now < end);
  });
}

/** What of an enrolment's money is still owed back, approved by finance or returned (minor units; the screen writes one line per state). */
export function refundTotals(refunds: readonly { status?: string; amountMinor?: number }[] | undefined): { owed: number; approved: number; returned: number } {
  const total = { owed: 0, approved: 0, returned: 0 };
  for (const refund of refunds ?? []) {
    const amount = refund.amountMinor ?? 0;
    if (refund.status === "REQUESTED") total.owed += amount;
    else if (refund.status === "APPROVED") total.approved += amount;
    else if (refund.status === "RECORDED") total.returned += amount;
  }
  return total;
}

// --- M47c: disputes of held sessions and refunds after settlement --------------------------------------------------------

export const OPS_GROUP_DISPUTES_HREF = "/platform/tutoring/group-disputes";
export const opsGroupDisputeHref = (disputeId: string) => `/platform/tutoring/group-disputes/${disputeId}`;
export const opsEnrolmentHref = (enrolmentId: string) => `/platform/tutoring/group-enrolments/${enrolmentId}`;

/**
 * What the family sees of its dispute of a session: none, open (being looked at) or the outcome. Only the API's own fields: the
 * note is never sent back, and "may report" is the API's `canDispute` (its window and its rules), never computed here.
 */
export type SessionDisputeState = "none" | "open" | "completed" | "refunded";

export function sessionDisputeState(session: Pick<GroupSession, "dispute">): SessionDisputeState {
  const d = session.dispute;
  if (!d) return "none";
  if (d.status !== "DECIDED") return "open";
  return d.outcome === "REFUNDED" ? "refunded" : "completed";
}

/** The sessions finance may refund now (the API's `refundable` per session), oldest first. */
export function refundableSessions<S extends { refundable?: boolean; seq?: number }>(sessions: readonly S[] | undefined): S[] {
  return [...(sessions ?? [])].filter((s) => s.refundable === true).sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0));
}

/** What a refund of the chosen sessions would return: the sum of the shares the API stated for the refundable ones among them. */
export function refundSelectionTotal(sessions: readonly { sessionId?: string; shareMinor?: number; refundable?: boolean }[] | undefined, chosen: ReadonlySet<string>): number {
  return (sessions ?? []).filter((s) => s.refundable === true && s.sessionId !== undefined && chosen.has(s.sessionId)).reduce((sum, s) => sum + (s.shareMinor ?? 0), 0);
}

/** How many whole days an open dispute has waited (0 for less than a day, or an unreadable instant). */
export function oldestOpenDays(openedAt: string | undefined, now: number): number {
  const at = openedAt ? Date.parse(openedAt) : Number.NaN;
  if (Number.isNaN(at) || now <= at) return 0;
  return Math.floor((now - at) / 86_400_000);
}

/** The number of open disputes over a tutor's sessions (a count: never who or why). */
export const openDisputesOf = (sessions: readonly { openDisputes?: number }[] | undefined): number => (sessions ?? []).reduce((sum, s) => sum + (s.openDisputes ?? 0), 0);
