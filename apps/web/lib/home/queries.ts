/**
 * The calls of home tutorials (M48w): a family asks a tutor to come to the learner's home, the tutor answers, and after an
 * acceptance the family gives the address. Everything here is personal and some of it is about a child (a first name, a grade,
 * the family's wishes): it lives in TanStack memory only, briefly (`HOME_GC_MS`), under keys that hold ids, a status and a
 * cursor, never in storage, an address, a title, a toast or a log.
 *
 * **The address is not a query.** `readFamilyAddress` and `readTutorAddress` are only ever called from a mutation of
 * `addressReadOptions` (`lib/home/address.ts`), whose `gcTime` is 0, and the answer is held in component state: a read
 * answers `Cache-Control: no-store`, is audited by the API and counted, so nothing keeps it. `putAddress` sends it once and
 * keeps nothing. No call here carries a price: home lessons have no payment on the platform.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { HomeReason, HomeRequestCreate, HomeStatus, TimeOption } from "./types";

/** A family's or a tutor's home requests stay in memory for three minutes after the screen is left. */
export const HOME_GC_MS = 3 * 60_000;
/** A page of requests. */
export const HOME_PAGE = 20;

export const hk = {
  root: ["home"] as const,
  family: ["home", "family"] as const,
  familyList: (status: HomeStatus | undefined) => ["home", "family", "list", status ?? "all"] as const,
  /** A first page read only to know whether the family has any request (My lessons shows its switch from it). */
  familyProbe: ["home", "family", "probe"] as const,
  familyOne: (requestId: string) => ["home", "family", "one", requestId] as const,
  tutor: ["home", "tutor"] as const,
  tutorList: (status: HomeStatus | undefined) => ["home", "tutor", "list", status ?? "all"] as const,
  tutorOne: (requestId: string) => ["home", "tutor", "one", requestId] as const,
};

const api = () => getBrowserApi();

// --- the family -------------------------------------------------------------------------------------------------------------

export async function fetchFamilyRequests(status: HomeStatus | undefined, cursor: string | undefined, limit: number = HOME_PAGE) {
  return unwrap(await api().GET("/api/v1/tutoring/home-requests", { params: { query: { status, cursor, limit } } }));
}

export async function fetchFamilyRequest(requestId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/home-requests/{id}", { params: { path: { id: requestId } } }));
}

/** Asks for a home lesson. The answer holds ids and state only (the idempotency store keeps it for a day). */
export async function createHomeRequest(body: HomeRequestCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/home-requests", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

/** Accepts the tutor's proposal: all of the proposed times, or exactly the ones given. Not idempotent (a repeat is 409). */
export async function acceptProposal(requestId: string, agreedTimes: readonly TimeOption[] | undefined) {
  return unwrap(await api().POST("/api/v1/tutoring/home-requests/{id}/accept-proposal", { params: { path: { id: requestId } }, body: agreedTimes ? { agreedTimes: [...agreedTimes] } : {} }));
}

export async function declineProposal(requestId: string, reasonCode: HomeReason) {
  return unwrap(await api().POST("/api/v1/tutoring/home-requests/{id}/decline", { params: { path: { id: requestId } }, body: { reasonCode } }));
}

export async function cancelFamilyRequest(requestId: string, reasonCode: HomeReason) {
  return unwrap(await api().POST("/api/v1/tutoring/home-requests/{id}/cancel", { params: { path: { id: requestId } }, body: { reasonCode } }));
}

/** Gives (or replaces) the address, once the tutor has accepted. Sent once, kept nowhere. */
export async function putAddress(requestId: string, address: string) {
  ensureOk(await api().PUT("/api/v1/tutoring/home-requests/{id}/address", { params: { path: { id: requestId } }, body: { address } }));
}

/** The family's read of the address. Only from `addressReadOptions`; the answer is `no-store`, audited and limited. */
export async function readFamilyAddress(requestId: string) {
  return unwrap(await api().GET("/api/v1/tutoring/home-requests/{id}/address", { params: { path: { id: requestId } } }));
}

// --- the tutor ---------------------------------------------------------------------------------------------------------------

export async function fetchTutorRequests(status: HomeStatus | undefined, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutors/me/home-requests", { params: { query: { status, cursor, limit: HOME_PAGE } } }));
}

export async function fetchTutorRequest(requestId: string) {
  return unwrap(await api().GET("/api/v1/tutors/me/home-requests/{id}", { params: { path: { id: requestId } } }));
}

/** Accepts all the preferred times, or exactly the ones given. */
export async function acceptRequest(requestId: string, agreedTimes: readonly TimeOption[] | undefined) {
  return unwrap(await api().POST("/api/v1/tutors/me/home-requests/{id}/accept", { params: { path: { id: requestId } }, body: agreedTimes ? { agreedTimes: [...agreedTimes] } : {} }));
}

export async function declineRequest(requestId: string, reasonCode: HomeReason) {
  return unwrap(await api().POST("/api/v1/tutors/me/home-requests/{id}/decline", { params: { path: { id: requestId } }, body: { reasonCode } }));
}

export async function proposeTimes(requestId: string, proposedTimes: readonly TimeOption[]) {
  return unwrap(await api().POST("/api/v1/tutors/me/home-requests/{id}/propose", { params: { path: { id: requestId } }, body: { proposedTimes: [...proposedTimes] } }));
}

export async function completeRequest(requestId: string) {
  return unwrap(await api().POST("/api/v1/tutors/me/home-requests/{id}/complete", { params: { path: { id: requestId } } }));
}

export async function cancelTutorRequest(requestId: string, reasonCode: HomeReason) {
  return unwrap(await api().POST("/api/v1/tutors/me/home-requests/{id}/cancel", { params: { path: { id: requestId } }, body: { reasonCode } }));
}

/** The tutor's read of the address (with the requesting adult's given name). Only from `addressReadOptions`. */
export async function readTutorAddress(requestId: string) {
  return unwrap(await api().GET("/api/v1/tutors/me/home-requests/{id}/address", { params: { path: { id: requestId } } }));
}
