import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import type { DisputeReason } from '@/lib/lessons/types';

import { GROUPS_PAGE } from './keys';
import type { ClassCreate, ClassUpdate, EnrolmentScope, FamilyCancelRequest, GroupEnrolmentCreate, GroupSearchParams, PlaceCreate, PlaceReason, SectionCreate, SectionUpdate, TutorCancelRequest } from './types';

/**
 * One call per endpoint of the group classes, typed from the generated client. Only the four creates (the hold, a request for a place, a
 * class, a weekly time) carry an `Idempotency-Key`, which the caller keeps for a retry of the same unchanged body. Cancel, publish, join and the
 * rest carry none (a join answer is a credential that is never replayed).
 */

// --- the family --------------------------------------------------------------------------------------------------------------

export const searchGroupClasses = (params: GroupSearchParams, cursor: string | undefined, limit: number) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/group-classes', { params: { query: { ...params, limit, ...(cursor ? { cursor } : {}) } } })));

export const fetchGroupClass = (classId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/group-classes/{classId}', { params: { path: { classId } } })));

/** Holds a place in a weekly time. The answer carries ids, the money and the hold's end only. */
export const holdEnrolment = (body: GroupEnrolmentCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/group-enrolments', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const fetchEnrolments = (scope: EnrolmentScope, cursor: string | undefined, limit: number = GROUPS_PAGE) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/group-enrolments', { params: { query: { scope, limit, ...(cursor ? { cursor } : {}) } } })));

export const fetchEnrolment = (enrolmentId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/group-enrolments/{enrolmentId}', { params: { path: { enrolmentId } } })));

/** The receipt of an enrolment the family paid (`GRC-` number; 404 `tutoring.receipt_not_found` while nothing was paid). Read once, kept only in memory. */
export const fetchGroupReceipt = (enrolmentId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/group-enrolments/{enrolmentId}/receipt', { params: { path: { enrolmentId } } })));

export const cancelEnrolment = (enrolmentId: string, reasonCode: FamilyCancelRequest['reasonCode']) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/group-enrolments/{enrolmentId}/cancel', { params: { path: { enrolmentId } }, body: { reasonCode } })));

/**
 * M47c: the booking adult reports a problem with one held session (a reason code and an optional note that only platform operations
 * read). Not idempotent (a repeat is 409); a report needs a connection and is never queued.
 */
export const disputeGroupSession = (enrolmentId: string, sessionId: string, body: { reasonCode: DisputeReason; note?: string }) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/group-enrolments/{enrolmentId}/sessions/{sessionId}/dispute', { params: { path: { enrolmentId, sessionId } }, body })));

/** A seat in a group session's classroom. The answer holds the provider's token: the caller keeps it in one component's state and nowhere else. Not idempotent. */
export const joinGroupSession = (sessionId: string, observe: boolean) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/group-sessions/{sessionId}/join', { params: { path: { sessionId } }, body: { observe } })));

// --- the tutor ----------------------------------------------------------------------------------------------------------------

export const fetchMyClasses = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/teaching/group-classes')));

export const createClass = (body: ClassCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-classes', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const updateClass = (classId: string, body: ClassUpdate) =>
  request(async () => unwrap(await api.PATCH('/api/v1/tutoring/teaching/group-classes/{classId}', { params: { path: { classId } }, body })));

export const submitClass = (classId: string) => request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-classes/{classId}/submit', { params: { path: { classId } } })));

export const archiveClass = (classId: string) => request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-classes/{classId}/archive', { params: { path: { classId } } })));

export const createSection = (classId: string, body: SectionCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-classes/{classId}/sections', { params: { path: { classId } }, body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const fetchMySection = (sectionId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/teaching/group-sections/{sectionId}', { params: { path: { sectionId } } })));

export const updateSection = (sectionId: string, body: SectionUpdate) =>
  request(async () => unwrap(await api.PATCH('/api/v1/tutoring/teaching/group-sections/{sectionId}', { params: { path: { sectionId } }, body })));

export const publishSection = (sectionId: string) => request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-sections/{sectionId}/publish', { params: { path: { sectionId } } })));

export const cancelSection = (sectionId: string, reasonCode: TutorCancelRequest['reasonCode']) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-sections/{sectionId}/cancel', { params: { path: { sectionId } }, body: { reasonCode } })));

// --- M47d: places in HOME classes (no money: a request, the tutor's answer, the venue on demand) ----------------------------------

/** Asks for a place for one learner. Nothing is paid or held. The answer holds ids and the time to answer by only. */
export const requestPlace = (body: PlaceCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/group-places', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const fetchPlaces = (scope: EnrolmentScope, cursor: string | undefined, limit: number = GROUPS_PAGE) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/group-places', { params: { query: { scope, limit, ...(cursor ? { cursor } : {}) } } })));

export const fetchPlace = (placeId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/group-places/{placeId}', { params: { path: { placeId } } })));

export const cancelPlace = (placeId: string, reasonCode: PlaceReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/group-places/{placeId}/cancel', { params: { path: { placeId } }, body: { reasonCode } })));

/** The venue to the adult of an accepted place: `no-store`, audited and counted by the API. Call it only through `revealVenue` (lib/groups/venue.ts). */
export const readFamilyVenue = (placeId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/group-places/{placeId}/venue', { params: { path: { placeId } } })));

export const acceptPlace = (placeId: string) => request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-places/{placeId}/accept', { params: { path: { placeId } } })));

export const declinePlace = (placeId: string, reasonCode: PlaceReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-places/{placeId}/decline', { params: { path: { placeId } }, body: { reasonCode } })));

export const removePlace = (placeId: string, reasonCode: PlaceReason) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/teaching/group-places/{placeId}/remove', { params: { path: { placeId } }, body: { reasonCode } })));

/** Gives or corrects the venue of one of the tutor's HOME weekly times (sealed by the API; the answer is the weekly time, never the venue). */
export const putVenue = (sectionId: string, venue: string) =>
  request(async () => unwrap(await api.PUT('/api/v1/tutoring/teaching/group-sections/{sectionId}/venue', { params: { path: { sectionId } }, body: { venue } })));

export const readTutorVenue = (sectionId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/teaching/group-sections/{sectionId}/venue', { params: { path: { sectionId } } })));
