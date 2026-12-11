import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { HOME_PAGE } from './keys';
import type { HomeReason, HomeRequestCreate, HomeStatus, TimeOption } from './types';

/**
 * One call per endpoint of home tutorials, typed from the generated client. Only the create carries an `Idempotency-Key` (the
 * caller keeps it for a retry of the same unchanged request); accepting a proposal, declining, cancelling, proposing, completing
 * and giving the address carry none (a repeat is refused by the API). No call here carries a price: home lessons have no payment on
 * the platform.
 *
 * **The address readers (`readFamilyAddress`, `readTutorAddress`) are called from one place only**, the `AddressReveal` mutation
 * (`addressReadOptions`, `gcTime: 0`), and `putAddress` from one place only, the address form: `privacy.test.ts` checks both.
 */

// --- the family -------------------------------------------------------------------------------------------------------------

export const fetchFamilyRequests = (status: HomeStatus | undefined, cursor: string | undefined, limit: number = HOME_PAGE) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/home-requests', { params: { query: { limit, ...(status ? { status } : {}), ...(cursor ? { cursor } : {}) } } })));

export const fetchFamilyRequest = (requestId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/home-requests/{id}', { params: { path: { id: requestId } } })));

/** Asks for a home lesson. The answer holds ids and state only. */
export const createHomeRequest = (body: HomeRequestCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/home-requests', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

/** Accepts the tutor's proposal: all of the proposed times (nothing sent), or exactly the ones given. Not idempotent (a repeat is 409). */
export const acceptProposal = (requestId: string, agreedTimes: readonly TimeOption[] | undefined) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/home-requests/{id}/accept-proposal', { params: { path: { id: requestId } }, body: agreedTimes ? { agreedTimes: [...agreedTimes] } : {} })));

export const declineProposal = (requestId: string, reasonCode: HomeReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/home-requests/{id}/decline', { params: { path: { id: requestId } }, body: { reasonCode } })));

export const cancelFamilyRequest = (requestId: string, reasonCode: HomeReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/home-requests/{id}/cancel', { params: { path: { id: requestId } }, body: { reasonCode } })));

/** Gives (or replaces) the address, once the tutor has accepted. Sent once, kept nowhere. */
export const putAddress = (requestId: string, address: string) =>
  request(async () => assertOk(await api.PUT('/api/v1/tutoring/home-requests/{id}/address', { params: { path: { id: requestId } }, body: { address } })));

/** The family's read of the address. Only from `addressReadOptions`; the answer is `no-store`, audited and limited. */
export const readFamilyAddress = (requestId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/home-requests/{id}/address', { params: { path: { id: requestId } } })));

// --- the tutor ---------------------------------------------------------------------------------------------------------------

export const fetchTutorRequests = (status: HomeStatus | undefined, cursor: string | undefined) =>
  request(async () => unwrap(await api.GET('/api/v1/tutors/me/home-requests', { params: { query: { limit: HOME_PAGE, ...(status ? { status } : {}), ...(cursor ? { cursor } : {}) } } })));

export const fetchTutorRequest = (requestId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutors/me/home-requests/{id}', { params: { path: { id: requestId } } })));

/** Accepts all the preferred times (nothing sent), or exactly the ones given. */
export const acceptRequest = (requestId: string, agreedTimes: readonly TimeOption[] | undefined) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/home-requests/{id}/accept', { params: { path: { id: requestId } }, body: agreedTimes ? { agreedTimes: [...agreedTimes] } : {} })));

export const declineRequest = (requestId: string, reasonCode: HomeReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/home-requests/{id}/decline', { params: { path: { id: requestId } }, body: { reasonCode } })));

export const proposeTimes = (requestId: string, proposedTimes: readonly TimeOption[]) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/home-requests/{id}/propose', { params: { path: { id: requestId } }, body: { proposedTimes: [...proposedTimes] } })));

export const completeRequest = (requestId: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/home-requests/{id}/complete', { params: { path: { id: requestId } } })));

export const cancelTutorRequest = (requestId: string, reasonCode: HomeReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/home-requests/{id}/cancel', { params: { path: { id: requestId } }, body: { reasonCode } })));

/** The tutor's read of the address (with the requesting adult's given name). Only from `addressReadOptions`. */
export const readTutorAddress = (requestId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutors/me/home-requests/{id}/address', { params: { path: { id: requestId } } })));
