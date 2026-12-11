import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { PAGE_SIZE } from './rules';
import type { BookingCreate, CancelRequest, DisputeRequest, Scope, TutorCancelRequest } from './types';

/**
 * One call per endpoint of the individual lessons, typed from the generated client. Only the hold carries an `Idempotency-Key`
 * (the caller keeps it for a retry of the same unchanged request); cancel, dispute and join carry none (a dispute and a join are
 * not idempotent: a repeat is refused by the API, and a join answer is a credential that is never replayed).
 */

// --- the family ----------------------------------------------------------------------------------------------------------------

export const fetchBookings = (scope: Scope, learnerId: string | undefined, cursor: string | undefined) =>
  request(async () =>
    unwrap(await api.GET('/api/v1/tutoring/bookings', { params: { query: { scope, limit: PAGE_SIZE, ...(learnerId ? { learnerId } : {}), ...(cursor ? { cursor } : {}) } } })),
  );

export const fetchBooking = (bookingId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/bookings/{bookingId}', { params: { path: { bookingId } } })));

/** The receipt of a paid lesson (booking adult only; 404 `tutoring.receipt_not_found` for a lesson without a payment of its own). Read once, kept only in memory. */
export const fetchReceipt = (bookingId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/bookings/{bookingId}/receipt', { params: { path: { bookingId } } })));

export const createBooking =(body: BookingCreate, idempotencyKey: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/bookings', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

export const cancelBooking = (bookingId: string, reasonCode: CancelRequest['reasonCode']) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/bookings/{bookingId}/cancel', { params: { path: { bookingId } }, body: { reasonCode } })));

export const disputeBooking = (bookingId: string, body: DisputeRequest) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/bookings/{bookingId}/dispute', { params: { path: { bookingId } }, body })));

/** The seat in the classroom. The answer carries the provider's token: the caller keeps it in one component's state and never anywhere else. */
export const joinBooking = (bookingId: string, observe: boolean) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/bookings/{bookingId}/join', { params: { path: { bookingId } }, body: { observe } })));

export const fetchFamilyNotice = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/family-notice')));

export const acceptFamilyNotice = (versionId: string) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/family-notice/accept', { body: { versionId } })));

// --- the tutor ------------------------------------------------------------------------------------------------------------------

export const fetchLessons = (scope: Scope, cursor: string | undefined) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/lessons', { params: { query: { scope, limit: PAGE_SIZE, ...(cursor ? { cursor } : {}) } } })));

export const fetchLesson = (bookingId: string) => request(async () => unwrap(await api.GET('/api/v1/tutoring/lessons/{bookingId}', { params: { path: { bookingId } } })));

export const cancelLesson = (bookingId: string, reasonCode: TutorCancelRequest['reasonCode']) =>
  request(async () => unwrap(await api.POST('/api/v1/tutoring/lessons/{bookingId}/cancel', { params: { path: { bookingId } }, body: { reasonCode } })));

/** The tutor's join: the same endpoint (the API answers the host seat to the tutor). */
export const joinLessonAsHost = (bookingId: string) => joinBooking(bookingId, false);

export const fetchWallet = () => request(async () => unwrap(await api.GET('/api/v1/tutoring/wallet')));

export const fetchWalletEntries = (cursor: string | undefined) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/wallet/entries', { params: { query: { limit: PAGE_SIZE, ...(cursor ? { cursor } : {}) } } })));
