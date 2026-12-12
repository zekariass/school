import type { components } from '@school/api-client';

type S = components['schemas'];

/** What the booking and the enrolment of the family carry: whether the adult may review, until when, and the own review. */
export type ReviewState = S['TutoringReviewState'];
export type OwnReview = S['TutoringOwnReview'];
export type ReviewCreate = S['TutoringReviewCreateRequest'];
export type ReviewEdit = S['TutoringReviewEditRequest'];
/** The tutor's own answer: a summary and a page of reviews. */
export type TutorReviews = S['TutoringTutorReviews'];
export type TutorReview = S['TutoringTutorReview'];
export type ReviewSummary = S['TutoringReviewSummary'];
/** What the public profile lists (no name, no id of the author, the booking or the child). */
export type PublicReview = S['TutorDirectoryReview'];
export type PublicReviewPage = S['CursorPageTutorDirectoryReview'];
export type DirectoryRating = S['TutorDirectoryRating'];

/** What the phone knows of a review's source: a paid lesson or a paid group enrolment (the API takes each at its own address). */
export type ReviewSource = { kind: 'booking' | 'enrolment'; id: string };

export const RATINGS = [1, 2, 3, 4, 5] as const;
export type Rating = (typeof RATINGS)[number];

/** The words of a review and of a reply: at most this many code points (the API's limit). */
export const REVIEW_TEXT_MAX = 1000;
