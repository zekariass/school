import { TUTORING_GC_MS, TUTORING_ROOT } from '@/lib/tutoring/keys';

/**
 * Query keys of the reviews of tutors (M50p). A review is a family's words about a lesson (a role label, a grade or age band, a
 * subject, a rating, plain text) and a tutor's reply, and the tutor's own list is the same: all of it lives under the memory-only
 * `tutoring` root (`isPersistableTutoringQuery`), so none of it is ever written to the phone, and `clearTutoringMemory` removes it at
 * sign-out. Keys hold ids and nothing else (a tutor id; the cursor is the query's page parameter, not part of the key).
 */
export const REVIEWS_SEGMENT = 'reviews';

export const rvk = {
  root: [TUTORING_ROOT, REVIEWS_SEGMENT] as const,
  /** A tutor's published reviews on the public profile. */
  profile: (tutorId: string) => [TUTORING_ROOT, REVIEWS_SEGMENT, 'profile', tutorId] as const,
  /** The tutor's own reviews with the summary. */
  tutor: [TUTORING_ROOT, REVIEWS_SEGMENT, 'tutor'] as const,
  /** One row of the tutor's own reviews: asked once to learn whether reviews are on (the summary's `reviewsEnabled`). */
  probe: [TUTORING_ROOT, REVIEWS_SEGMENT, 'probe'] as const,
};

/** Reviews stay in memory for the usual three minutes after the screen is left. */
export const REVIEWS_GC_MS = TUTORING_GC_MS;
export const REVIEWS_PAGE = 10;
/** At most this many pages are read into memory at once (ten reviews each). */
export const REVIEWS_MAX_PAGES = 10;

export function nextReviewPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= REVIEWS_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
