import { knownAgeBand } from '@/lib/lessons/rules';

import { RATINGS, REVIEW_TEXT_MAX, type OwnReview, type Rating, type ReviewState, type ReviewSummary } from './types';

/**
 * The pure rules of the review screens (M50p). Nothing here reads a name: a review is shown by the role label the API gives
 * (`PARENT` or `LEARNER`), the learner's curriculum level (or age band) and the subject. What the person may do comes from the API's
 * `review` state of the booking or the enrolment, never from the lesson's status.
 */

/** A rating is a whole number from 1 to 5. */
export function isRating(value: unknown): value is Rating {
  return typeof value === 'number' && (RATINGS as readonly number[]).includes(value);
}

/** The average as one decimal ("4.5", "4.0"), kept within 1 to 5; empty when the API sent none. */
export function averageText(average: number | undefined): string {
  if (average === undefined || !Number.isFinite(average)) return '';
  return Math.min(5, Math.max(1, average)).toFixed(1);
}

/** How many of the five stars are drawn full for an average: whole stars only (the number beside them is the exact value). */
export function filledStars(average: number | undefined): number {
  if (average === undefined || !Number.isFinite(average)) return 0;
  return Math.min(5, Math.max(0, Math.round(average)));
}

/** Characters as people count them (code points, as the API does): an emoji is one, not two. */
export function codePointCount(text: string): number {
  return Array.from(text).length;
}

/** The first `max` code points of `text`; a character made of two UTF-16 units (an emoji) is never cut in half. */
export function limitCodePoints(text: string, max: number = REVIEW_TEXT_MAX): string {
  let count = 0;
  let end = 0;
  for (const point of text) {
    if (count === max) return text.slice(0, end);
    count += 1;
    end += point.length;
  }
  return text;
}

export type DraftProblem = 'rating' | 'tooLong';

/** The draft of a review as the sheet checks it before it asks (the API checks again). */
export function draftProblem(rating: number | undefined, text: string): DraftProblem | null {
  if (!isRating(rating)) return 'rating';
  if (codePointCount(text.trim()) > REVIEW_TEXT_MAX) return 'tooLong';
  return null;
}

/** A reply is the tutor's words, 1 to 1,000 code points. */
export function replyProblem(text: string): 'empty' | 'tooLong' | null {
  const length = codePointCount(text.trim());
  if (length === 0) return 'empty';
  return length > REVIEW_TEXT_MAX ? 'tooLong' : null;
}

/** The request of a new review: the rating and the words only when there are any. */
export function createBody(rating: Rating, text: string): { rating: number; text?: string } {
  const trimmed = text.trim();
  return trimmed ? { rating, text: trimmed } : { rating };
}

/** The request of the one edit: only what changed (the API needs at least one field); null when nothing changed. */
export function editBody(current: Pick<OwnReview, 'rating' | 'text'>, rating: number, text: string): { rating?: number; text?: string; clearText?: boolean } | null {
  const trimmed = text.trim();
  const body: { rating?: number; text?: string; clearText?: boolean } = {};
  if (rating !== current.rating) body.rating = rating;
  if (trimmed !== (current.text ?? '')) {
    if (trimmed === '') body.clearText = true;
    else body.text = trimmed;
  }
  return Object.keys(body).length === 0 ? null : body;
}

/**
 * What the family may do with a lesson's or a class's review, from the API's state alone: `none` (the state is absent while
 * reviews are off, or the adult may not review: nothing is drawn), `write` ("Rate this lesson") or `own` (the review is shown with
 * Edit and Withdraw only when the API says `canEdit` and `canWithdraw`).
 */
export type ReviewControl = 'none' | 'write' | 'own';

export function reviewControl(state: ReviewState | undefined): ReviewControl {
  if (!state) return 'none';
  if (state.review) return 'own';
  return state.canReview === true ? 'write' : 'none';
}

/** The state of the family's own review: published, hidden by moderation (only the author still reads it) or withdrawn. */
export type OwnStatus = 'published' | 'hidden' | 'withdrawn';

export function ownStatus(review: Pick<OwnReview, 'status'>): OwnStatus {
  if (review.status === 'WITHDRAWN') return 'withdrawn';
  if (review.status === 'HIDDEN_BY_MODERATION') return 'hidden';
  return 'published';
}

/** The sheet is "Edit your review" when it was given the own review, and "Rate" otherwise. */
export const isEditing = (current: OwnReview | undefined): current is OwnReview => current !== undefined && !!current.id;

// --- the label of an author ------------------------------------------------------------------------------------------------------------

/** The learner's curriculum level for display (its name in the language, else English, else any), else nothing. */
export function gradeOf(names: { [key: string]: string } | undefined, locale: string): string {
  const all = names ?? {};
  return all[locale] ?? all.en ?? Object.values(all)[0] ?? '';
}

/** What a review shows of its author: only these fields are read, whatever else an answer might carry. */
export interface AuthorFields {
  authorRole?: string | undefined;
  ageBand?: string | undefined;
  grade?: { [key: string]: string } | undefined;
  subject?: string | undefined;
}

export interface AuthorTexts {
  parent: string;
  learner: string;
  /** The words of a known age band (`mobile.lessons.tutor.ageBand.*`). */
  ageBand: (band: NonNullable<ReturnType<typeof knownAgeBand>>) => string;
}

/**
 * The line "Parent · Grade 5 · Mathematics": the role label (anything but `LEARNER` reads as Parent, the safe default), the curriculum
 * level, else the age band, and the subject. **Never a name**: the function reads these four fields and nothing else.
 */
export function authorLine(review: AuthorFields, locale: string, texts: AuthorTexts): string {
  const grade = gradeOf(review.grade, locale);
  const band = knownAgeBand(review.ageBand);
  return [review.authorRole === 'LEARNER' ? texts.learner : texts.parent, grade || (band ? texts.ageBand(band) : ''), review.subject ?? '']
    .map((part) => part.trim())
    .filter(Boolean)
    .join(' · ');
}

// --- the tutor's own screen -----------------------------------------------------------------------------------------------------------

/** Whether the tutor's hub offers the Reviews tab: only once the API says reviews are on in the tutor's country. */
export const reviewsAreOn = (summary: ReviewSummary | undefined): boolean => summary?.reviewsEnabled === true;

/**
 * The state of the tutor's Reviews screen from the API's summary: `off` (reviews are not open in the country), `notPublic` (fewer
 * different families than the platform's minimum: nobody sees the reviews, the tutor neither) or `public` (families see the rating
 * and the reviews). `unknown` until the first answer.
 */
export type TutorReviewsState = 'unknown' | 'off' | 'notPublic' | 'public';

export function tutorReviewsState(summary: ReviewSummary | undefined): TutorReviewsState {
  if (!summary) return 'unknown';
  if (summary.reviewsEnabled === false) return 'off';
  if (summary.reviewsEnabled !== true) return 'unknown';
  return summary.shownPublicly === true ? 'public' : 'notPublic';
}

/** The platform's minimum number of different families, when the API sent a usable one. */
export function publicMinimum(summary: ReviewSummary | undefined): number | null {
  const min = summary?.publicMinimum;
  return typeof min === 'number' && Number.isInteger(min) && min > 0 ? min : null;
}

/** Whether the tutor's summary has a rating line to draw: only while the reviews are public and there is at least one. */
export function showsTutorRating(summary: ReviewSummary | undefined): boolean {
  return tutorReviewsState(summary) === 'public' && (summary?.count ?? 0) > 0 && Number.isFinite(summary?.average);
}

// --- ratings on the directory --------------------------------------------------------------------------------------------------------

export interface RatingLine {
  /** `4.5`, or empty when there is no rating. */
  average: string;
  stars: number;
  count: number | null;
  recentlyBooked: number | null;
}

/**
 * What a card or a profile draws of the API's `rating` and `recentlyBooked`: both are absent until the platform's minimums are met
 * (and while reviews are off), and then **nothing is drawn**: no "0 reviews", no empty stars, no note. Numbers are exactly what the
 * API said; a missing or odd value is not drawn.
 */
export function ratingLine(rating: { average?: number | undefined; count?: number | undefined } | undefined, recentlyBooked: number | undefined): RatingLine | null {
  const average = rating && typeof rating.average === 'number' && Number.isFinite(rating.average) ? rating.average : undefined;
  const count = rating && typeof rating.count === 'number' && Number.isInteger(rating.count) && rating.count >= 0 ? rating.count : null;
  const booked = typeof recentlyBooked === 'number' && Number.isInteger(recentlyBooked) && recentlyBooked >= 0 ? recentlyBooked : null;
  if (average === undefined && booked === null) return null;
  return { average: averageText(average), stars: filledStars(average), count: average === undefined ? null : count, recentlyBooked: booked };
}
