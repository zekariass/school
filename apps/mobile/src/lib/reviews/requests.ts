import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';

import { REVIEWS_PAGE } from './keys';
import type { ReviewCreate, ReviewEdit, ReviewSource } from './types';

/**
 * One call per endpoint of the reviews, typed from the generated client. Only the two creates (a review, a reply) carry an
 * `Idempotency-Key` (the caller keeps it for a retry of the same unchanged request); the one edit and the withdrawal carry none.
 */

/** One page of a tutor's published reviews (newest first); an empty page while the API shows none. */
export const fetchPublicReviews = (tutorId: string, cursor: string | undefined) =>
  request(async () =>
    unwrap(await api.GET('/api/v1/tutor-directory/tutors/{tutorId}/reviews', { params: { path: { tutorId }, query: { limit: REVIEWS_PAGE, ...(cursor ? { cursor } : {}) } } })),
  );

/** The tutor's own reviews with the summary. `limit` 1 is the probe that learns whether reviews are on. */
export const fetchTutorReviews = (cursor: string | undefined, limit: number = REVIEWS_PAGE) =>
  request(async () => unwrap(await api.GET('/api/v1/tutoring/teaching/reviews', { params: { query: { limit, ...(cursor ? { cursor } : {}) } } })));

/** Writes the review of a paid, completed lesson or class. */
export const createReview = (source: ReviewSource, body: ReviewCreate, idempotencyKey: string) =>
  request(async () => {
    const headers = { 'Idempotency-Key': idempotencyKey };
    if (source.kind === 'booking') {
      return unwrap(await api.POST('/api/v1/tutoring/bookings/{bookingId}/review', { params: { path: { bookingId: source.id } }, body, headers }));
    }
    return unwrap(await api.POST('/api/v1/tutoring/group-enrolments/{enrolmentId}/review', { params: { path: { enrolmentId: source.id } }, body, headers }));
  });

export const editReview = (reviewId: string, body: ReviewEdit) =>
  request(async () => unwrap(await api.PATCH('/api/v1/tutoring/reviews/{reviewId}', { params: { path: { reviewId } }, body })));

export const withdrawReview = (reviewId: string) => request(async () => assertOk(await api.DELETE('/api/v1/tutoring/reviews/{reviewId}', { params: { path: { reviewId } } })));

/** The tutor's one reply. */
export const replyToReview = (reviewId: string, text: string, idempotencyKey: string) =>
  request(async () =>
    unwrap(await api.POST('/api/v1/tutoring/teaching/reviews/{reviewId}/reply', { params: { path: { reviewId } }, body: { text }, headers: { 'Idempotency-Key': idempotencyKey } })),
  );
