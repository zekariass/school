/**
 * The calls of reviews of tutors (M50w). A review is a family's words about a lesson (a role label, a grade or age band, a subject,
 * a rating and plain text) and a tutor's reply: it lives in TanStack memory only, briefly (`REVIEWS_GC_MS`), under keys that hold ids
 * and a cursor, never in storage, an address, the document title, a toast or a log. Nothing here is a name.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { ReviewCreate, ReviewEdit, ReviewSource } from "./types";

export const REVIEWS_GC_MS = 3 * 60_000;
export const REVIEWS_PAGE = 10;

export const rvk = {
  root: ["reviews"] as const,
  profile: (tutorId: string) => ["reviews", "profile", tutorId] as const,
  tutor: ["reviews", "tutor"] as const,
  probe: ["reviews", "probe"] as const,
};

const api = () => getBrowserApi();

/** One page of a tutor's published reviews (newest first); an empty page while the API shows none. */
export async function fetchPublicReviews(tutorId: string, cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutor-directory/tutors/{tutorId}/reviews", { params: { path: { tutorId }, query: { cursor, limit: REVIEWS_PAGE } } }));
}

/** The tutor's own reviews with the summary. */
export async function fetchTutorReviews(cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutoring/teaching/reviews", { params: { query: { cursor, limit: REVIEWS_PAGE } } }));
}

/** Writes the review of a paid, completed lesson or class. Idempotent: the caller keeps one key while the same request is retried. */
export async function createReview(source: ReviewSource, body: ReviewCreate, idempotencyKey: string) {
  const headers = { "Idempotency-Key": idempotencyKey };
  if (source.kind === "booking") {
    return unwrap(await api().POST("/api/v1/tutoring/bookings/{bookingId}/review", { params: { path: { bookingId: source.id } }, body, headers }));
  }
  return unwrap(await api().POST("/api/v1/tutoring/group-enrolments/{enrolmentId}/review", { params: { path: { enrolmentId: source.id } }, body, headers }));
}

export async function editReview(reviewId: string, body: ReviewEdit) {
  return unwrap(await api().PATCH("/api/v1/tutoring/reviews/{reviewId}", { params: { path: { reviewId } }, body }));
}

export async function withdrawReview(reviewId: string) {
  ensureOk(await api().DELETE("/api/v1/tutoring/reviews/{reviewId}", { params: { path: { reviewId } } }));
}

/** The tutor's one reply. Idempotent. */
export async function replyToReview(reviewId: string, text: string, idempotencyKey: string) {
  return unwrap(
    await api().POST("/api/v1/tutoring/teaching/reviews/{reviewId}/reply", { params: { path: { reviewId } }, body: { text }, headers: { "Idempotency-Key": idempotencyKey } }),
  );
}
