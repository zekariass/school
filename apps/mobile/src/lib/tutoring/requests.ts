import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { SAVED_MAX_PAGES, SAVED_PAGE_SIZE } from './keys';
import type { Learner, LearnerCreate, LearnerUpdate, ServiceCreate, ServiceUpdate, TimeOffRequest } from './types';

/**
 * One call per endpoint, typed from the generated client. Learners, saved tutors and slots are read and written in memory only.
 * Creates carry an `Idempotency-Key` that the caller keeps for a retry of the same unchanged form (the API may not require it yet);
 * updates, deletes, pause and resume carry none.
 */

// --- families ----------------------------------------------------------------------------------------------------------

export const fetchLearners = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/learners')));

export const createLearner = (body: LearnerCreate, idempotencyKey: string): Promise<Learner> =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/learners', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const updateLearner = (learnerId: string, body: LearnerUpdate): Promise<Learner> =>
  request(async () => unwrap(await api.PATCH('/api/v1/tutoring/learners/{learnerId}', { params: { path: { learnerId } }, body })));

export const deleteLearner = (learnerId: string) =>
  request(async () => assertOk(await api.DELETE('/api/v1/tutoring/learners/{learnerId}', { params: { path: { learnerId } } })));

/** The whole saved list, newest first: the API pages at 20, so a few calls (at most 200 tutors) fetch it. */
export async function fetchSaved() {
  const items = [];
  let cursor: string | undefined;
  for (let page = 0; page < SAVED_MAX_PAGES; page += 1) {
    const result = await request(async () =>
      unwrap(await api.GET('/api/v1/tutoring/saved-tutors', { params: { query: { limit: SAVED_PAGE_SIZE, ...(cursor ? { cursor } : {}) } } })),
    );
    items.push(...result.items);
    cursor = result.nextCursor;
    if (!cursor) break;
  }
  return items;
}

export const saveTutor = (tutorId: string) =>
  request(async () => assertOk(await api.PUT('/api/v1/tutoring/saved-tutors/{tutorId}', { params: { path: { tutorId } } })));

export const unsaveTutor = (tutorId: string) =>
  request(async () => assertOk(await api.DELETE('/api/v1/tutoring/saved-tutors/{tutorId}', { params: { path: { tutorId } } })));

export const fetchSlots = (tutorId: string, serviceId: string, query: { duration: number; from: string; to: string }) =>
  request(async () => unwrap(await api.GET('/api/v1/tutor-directory/tutors/{tutorId}/services/{serviceId}/slots', { params: { path: { tutorId, serviceId }, query } })));

// --- the tutor's own side ----------------------------------------------------------------------------------------------

export const fetchTutorCapabilities = () => request(async () => unwrap(await api.GET('/api/v1/tutors/capabilities')));
export const fetchOwnProfile = () => request(async () => unwrap(await api.GET('/api/v1/tutors/me')));
/** Whether the listing is free in this tutor's country (`listingMode`) and whether the listing is in the directory. */
export const fetchOwnPreview = () => request(async () => unwrap(await api.GET('/api/v1/tutors/me/directory-preview')));
export const fetchOwnServices = () => request(async () => unwrap(await api.GET('/api/v1/tutors/me/services')));

export const createService = (body: ServiceCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/services', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const updateService = (serviceId: string, body: ServiceUpdate) =>
  request(async () => unwrap(await api.PATCH('/api/v1/tutors/me/services/{serviceId}', { params: { path: { serviceId } }, body })));

export const deleteService = (serviceId: string) =>
  request(async () => assertOk(await api.DELETE('/api/v1/tutors/me/services/{serviceId}', { params: { path: { serviceId } } })));

export const pauseService = (serviceId: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/services/{serviceId}/pause', { params: { path: { serviceId } } })));

export const resumeService = (serviceId: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/services/{serviceId}/resume', { params: { path: { serviceId } } })));

export const fetchTimeOff = () => request(async () => unwrap(await api.GET('/api/v1/tutors/me/availability/exceptions')));

export const addTimeOff = (body: TimeOffRequest, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutors/me/availability/exceptions', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const deleteTimeOff = (exceptionId: string) =>
  request(async () => assertOk(await api.DELETE('/api/v1/tutors/me/availability/exceptions/{exceptionId}', { params: { path: { exceptionId } } })));
