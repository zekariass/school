/**
 * The calls of group classes (M47w). What a family reads (a class, its times, an enrolment with a child's first name) and what a
 * tutor reads (a roster of first names, age bands and grades) is personal: it lives in TanStack memory only, briefly
 * (`GROUPS_GC_MS`), under keys that hold ids, a scope and a cursor, never in storage, an address, a title, a toast or a log. The
 * class search is counted by the API (per person and per day): it is asked for with a button, never on its own, and the filters
 * stay in component state. The classroom's token is **not** here as a query: `joinGroupSession` is only ever called from a
 * mutation with `gcTime: 0`, and its answer is held in component state.
 */
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { DisputeDecisionReason, DisputeReason, PlatformRefundReason } from "@/lib/lessons/types";
import type { ClassCreate, ClassUpdate, FamilyCancelReason, PlaceReason, GroupDisputeOutcome, GroupDisputeStatus, GroupEnrolmentCreate, PlatformCancelReason, SectionCreate, SectionUpdate, TutorCancelReason } from "./types";

/** A family's or a tutor's group data stays in memory for three minutes after the screen is left. */
export const GROUPS_GC_MS = 3 * 60_000;
/** The console's lists: a minute. */
export const GROUPS_OPS_GC_MS = 60_000;
/** A search or a class answer is shown again without asking for two minutes (going back from the detail costs no search). */
export const GROUPS_STALE_MS = 2 * 60_000;
/** How often a held enrolment (or a session about to open) is read again. */
export const GROUP_HOLD_POLL_MS = 30_000;
/** A page of the family's enrolments and of the console's list. */
export const GROUPS_PAGE = 20;

/** Options of the reads the API counts: never repeated on their own. */
export const GROUP_COUNTED_READ = {
  gcTime: GROUPS_GC_MS,
  staleTime: GROUPS_STALE_MS,
  refetchOnWindowFocus: false,
  refetchOnReconnect: false,
  retry: false,
} as const;

export interface GroupSearchParams {
  q?: string;
  subjectId?: string;
  levelId?: string;
  ageGroup?: "PRIMARY" | "LOWER_SECONDARY" | "UPPER_SECONDARY" | "ADULT";
  minPrice?: number;
  maxPrice?: number;
  deliveryMode?: string;
  mediaFormat?: "VIDEO" | "AUDIO";
  tutorId?: string;
  day?: number;
  timeFrom?: string;
  timeTo?: string;
  seatsAvailable?: boolean;
}

export type EnrolmentScope = "UPCOMING" | "PAST";

export const gk = {
  root: ["groups"] as const,
  search: (params: GroupSearchParams) => ["groups", "search", params] as const,
  detail: (classId: string) => ["groups", "class", classId] as const,
  enrolments: (scope: EnrolmentScope) => ["groups", "enrolments", scope] as const,
  enrolmentsRoot: ["groups", "enrolments"] as const,
  places: (scope: EnrolmentScope) => ["groups", "places", scope] as const,
  placesRoot: ["groups", "places"] as const,
  place: (placeId: string) => ["groups", "place", placeId] as const,
  existing: (sectionId: string) => ["groups", "existing", sectionId] as const,
  probe: ["groups", "probe"] as const,
  enrolment: (enrolmentId: string) => ["groups", "enrolment", enrolmentId] as const,
  mine: ["groups", "mine"] as const,
  myClass: (classId: string) => ["groups", "mine", classId] as const,
  mySection: (sectionId: string) => ["groups", "section", sectionId] as const,
  opsSections: (filters: object) => ["groups", "ops", "sections", filters] as const,
  opsSection: (sectionId: string) => ["groups", "ops", "section", sectionId] as const,
  opsRoot: ["groups", "ops"] as const,
  opsDisputes: (filters: object) => ["groups", "ops", "disputes", filters] as const,
  opsDispute: (disputeId: string) => ["groups", "ops", "dispute", disputeId] as const,
  opsEnrolment: (enrolmentId: string) => ["groups", "ops", "enrolment", enrolmentId] as const,
};

const api = () => getBrowserApi();

// --- the family ------------------------------------------------------------------------------------------------------------

export async function searchGroupClasses(params: GroupSearchParams, cursor: string | undefined, limit: number) {
  return unwrap(await api().GET("/api/v1/tutoring/group-classes", { params: { query: { ...params, cursor, limit } } }));
}

export async function fetchGroupClass(classId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/group-classes/{classId}", { params: { path: { classId } } }));
}

/** Holds a place in a weekly time. The answer carries ids, times and the money only (it is idempotent, so it holds no name). */
export async function holdEnrolment(body: GroupEnrolmentCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/group-enrolments", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function fetchEnrolments(scope: EnrolmentScope, cursor: string | undefined, limit: number = GROUPS_PAGE) {
  return unwrap(await api().GET("/api/v1/tutoring/group-enrolments", { params: { query: { scope, cursor, limit } } }));
}

/** Whether the family has any enrolment at all (one row of each scope): the switch of "My lessons" shows the group list only then. */
export async function probeEnrolments(): Promise<boolean> {
  const upcoming = await fetchEnrolments("UPCOMING", undefined, 1);
  if (upcoming.items.length > 0) return true;
  if ((await fetchEnrolments("PAST", undefined, 1)).items.length > 0) return true;
  // M47d: a request or a place in a HOME class is a group lesson too (the answer is 403 while home tutorials are off: then there is none)
  try {
    if ((await fetchPlaces("UPCOMING", undefined, 1)).items.length > 0) return true;
    return (await fetchPlaces("PAST", undefined, 1)).items.length > 0;
  } catch {
    return false;
  }
}

export async function fetchEnrolment(enrolmentId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/group-enrolments/{enrolmentId}", { params: { path: { enrolmentId } } }));
}

export async function cancelEnrolment(enrolmentId: string, reasonCode: FamilyCancelReason) {
  return unwrap(await api().POST("/api/v1/tutoring/group-enrolments/{enrolmentId}/cancel", { params: { path: { enrolmentId } }, body: { reasonCode } }));
}

/**
 * M47c: the booking adult reports a problem with one held session (a reason code and an optional note that only platform operations
 * read). Not idempotent: a repeat is 409, so it is sent from a mutation that is stopped while it runs; the note stays in the dialog's state.
 */
export async function disputeGroupSession(enrolmentId: string, sessionId: string, body: { reasonCode: DisputeReason; note?: string }) {
  return unwrap(await api().POST("/api/v1/tutoring/group-enrolments/{enrolmentId}/sessions/{sessionId}/dispute", { params: { path: { enrolmentId, sessionId } }, body }));
}

/** A seat in a group session's classroom. The answer holds the provider's token: the caller keeps it in memory and nowhere else. Not idempotent. */
export async function joinGroupSession(sessionId: string, observe: boolean) {
  return unwrap(await api().POST("/api/v1/tutoring/group-sessions/{sessionId}/join", { params: { path: { sessionId } }, body: { observe } }));
}

// --- M47d: places in HOME classes (no money: a request, the tutor's answer, the venue on demand) -------------------------------------

/** Asks for a place for one learner. The answer holds ids and the time to answer by only (it is idempotent, so it holds no name). */
export async function requestPlace(body: { learnerId: string; sectionId: string }, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/group-places", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function fetchPlaces(scope: EnrolmentScope, cursor: string | undefined, limit: number = GROUPS_PAGE) {
  return unwrap(await api().GET("/api/v1/tutoring/group-places", { params: { query: { scope, cursor, limit } } }));
}

export async function fetchPlace(placeId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/group-places/{placeId}", { params: { path: { placeId } } }));
}

export async function cancelPlace(placeId: string, reasonCode: PlaceReason) {
  return unwrap(await api().POST("/api/v1/tutoring/group-places/{placeId}/cancel", { params: { path: { placeId } }, body: { reasonCode } }));
}

/** The venue to the adult of an accepted place: `no-store`, audited and counted by the API; call it only from a one-shot mutation (`lib/groups/venue.ts`). */
export async function readFamilyVenue(placeId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/group-places/{placeId}/venue", { params: { path: { placeId } } }));
}

export async function acceptPlace(placeId: string) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-places/{placeId}/accept", { params: { path: { placeId } } }));
}

export async function declinePlace(placeId: string, reasonCode: PlaceReason) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-places/{placeId}/decline", { params: { path: { placeId } }, body: { reasonCode } }));
}

export async function removePlace(placeId: string, reasonCode: PlaceReason) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-places/{placeId}/remove", { params: { path: { placeId } }, body: { reasonCode } }));
}

/** Gives or corrects the venue of one of the tutor's HOME weekly times (sealed by the API; the answer is the weekly time, never the venue). */
export async function putVenue(sectionId: string, venue: string) {
  return unwrap(await api().PUT("/api/v1/tutoring/teaching/group-sections/{sectionId}/venue", { params: { path: { sectionId } }, body: { venue } }));
}

export async function readTutorVenue(sectionId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/teaching/group-sections/{sectionId}/venue", { params: { path: { sectionId } } }));
}

// --- the tutor ---------------------------------------------------------------------------------------------------------------

export const fetchMyClasses = async () => unwrap(await api().GET("/api/v1/tutoring/teaching/group-classes"));

export async function fetchMyClass(classId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/teaching/group-classes/{classId}", { params: { path: { classId } } }));
}

export async function createClass(body: ClassCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-classes", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function updateClass(classId: string, body: ClassUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutoring/teaching/group-classes/{classId}", { params: { path: { classId } }, body }));
}

export async function submitClass(classId: string) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-classes/{classId}/submit", { params: { path: { classId } } }));
}

export async function archiveClass(classId: string) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-classes/{classId}/archive", { params: { path: { classId } } }));
}

export async function createSection(classId: string, body: SectionCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-classes/{classId}/sections", { params: { path: { classId } }, body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function fetchMySection(sectionId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/teaching/group-sections/{sectionId}", { params: { path: { sectionId } } }));
}

export async function updateSection(sectionId: string, body: SectionUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutoring/teaching/group-sections/{sectionId}", { params: { path: { sectionId } }, body }));
}

export async function publishSection(sectionId: string) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-sections/{sectionId}/publish", { params: { path: { sectionId } } }));
}

export async function cancelSection(sectionId: string, reasonCode: TutorCancelReason) {
  return unwrap(await api().POST("/api/v1/tutoring/teaching/group-sections/{sectionId}/cancel", { params: { path: { sectionId } }, body: { reasonCode } }));
}

// --- the console -------------------------------------------------------------------------------------------------------------

export interface OpsSectionFilters {
  status?: string;
}

export async function fetchOpsSections(filters: OpsSectionFilters, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-sections", { params: { query: { status: filters.status as never, cursor, limit: 25 } } }));
}

export async function fetchOpsSection(sectionId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-sections/{sectionId}", { params: { path: { sectionId } } }));
}

export async function opsCancelSection(sectionId: string, reasonCode: PlatformCancelReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/group-sections/{sectionId}/cancel", { params: { path: { sectionId } }, body: { reasonCode } }));
}

export async function opsCancelEnrolment(enrolmentId: string, reasonCode: PlatformCancelReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/group-enrolments/{enrolmentId}/cancel", { params: { path: { enrolmentId } }, body: { reasonCode } }));
}

// --- M47c: disputes of held sessions (operations) and refunds after settlement (finance) ---------------------------------------

/** The disputes of group sessions by status, oldest first: ids, the session, the share and codes (never the family's note). */
export async function fetchOpsGroupDisputes(status: GroupDisputeStatus | undefined, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-disputes", { params: { query: { ...(status ? { status } : {}), cursor, limit: 25 } } }));
}

/** One dispute with the family's note: an audited, rate-limited read, asked for once per view (never refetched, `gcTime` 0). */
export async function fetchOpsGroupDispute(disputeId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-disputes/{disputeId}", { params: { path: { disputeId } } }));
}

export async function opsDecideGroupDispute(disputeId: string, outcome: GroupDisputeOutcome, reasonCode: DisputeDecisionReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/group-disputes/{disputeId}/decision", { params: { path: { disputeId } }, body: { outcome, reasonCode } }));
}

/** One enrolment with what it paid per session and what became of each share (an audited, rate-limited read). */
export async function fetchOpsEnrolment(enrolmentId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-enrolments/{enrolmentId}", { params: { path: { enrolmentId } } }));
}

/** Finance refunds held sessions of an enrolment after settlement (no `Idempotency-Key`: the refund steps are not idempotent). */
export async function financeRefundSessions(enrolmentId: string, sessionIds: readonly string[], reasonCode: PlatformRefundReason) {
  return unwrap(await api().POST("/api/v1/platform/tutoring/group-enrolments/{enrolmentId}/refund", { params: { path: { enrolmentId } }, body: { sessionIds: [...sessionIds], reasonCode } }));
}
