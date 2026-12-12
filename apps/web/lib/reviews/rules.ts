import type { OwnReview, PublicReview, Rating, ReviewState, TutorReview } from "./types";
import { RATINGS, REVIEW_TEXT_MAX } from "./types";

/** A rating is a whole number from 1 to 5. */
export function isRating(value: unknown): value is Rating {
  return typeof value === "number" && (RATINGS as readonly number[]).includes(value);
}

/** The average as one decimal ("4.5", "4.0"), never rounded up past 5. */
export function averageText(average: number | undefined, locale: string): string {
  if (average === undefined || !Number.isFinite(average)) return "";
  return new Intl.NumberFormat(locale, { minimumFractionDigits: 1, maximumFractionDigits: 1 }).format(Math.min(5, Math.max(1, average)));
}

/** How many of the five stars are full for an average (the nearest half is drawn full or empty: whole stars only). */
export function filledStars(average: number | undefined): number {
  if (average === undefined || !Number.isFinite(average)) return 0;
  return Math.min(5, Math.max(0, Math.round(average)));
}

export type DraftProblem = "rating" | "tooLong";

/** The draft of a review or a reply as the dialog checks it before it asks (the API checks again). */
export function draftProblem(rating: number | undefined, text: string, ratingRequired = true): DraftProblem | null {
  if (ratingRequired && !isRating(rating)) return "rating";
  if ([...text.trim()].length > REVIEW_TEXT_MAX) return "tooLong";
  return null;
}

/** A reply is the tutor's words, 1 to 1,000 characters. */
export function replyProblem(text: string): "empty" | "tooLong" | null {
  const length = [...text.trim()].length;
  if (length === 0) return "empty";
  return length > REVIEW_TEXT_MAX ? "tooLong" : null;
}

/** The request of an edit: only what changed (the API needs at least one field). */
export function editBody(current: OwnReview, rating: number, text: string): { rating?: number; text?: string; clearText?: boolean } | null {
  const trimmed = text.trim();
  const body: { rating?: number; text?: string; clearText?: boolean } = {};
  if (rating !== current.rating) body.rating = rating;
  if (trimmed !== (current.text ?? "")) {
    if (trimmed === "") body.clearText = true;
    else body.text = trimmed;
  }
  return Object.keys(body).length === 0 ? null : body;
}

/** What the person may do with a lesson's or a class's review, from the API's state alone (never from the status of the lesson). */
export type ReviewControl = "none" | "write" | "own";

export function reviewControl(state: ReviewState | undefined): ReviewControl {
  if (!state) return "none";
  if (state.review) return "own";
  return state.canReview ? "write" : "none";
}

/** The learner's grade for display (the school's own label, else the curriculum level's name in the language), else nothing. */
export function gradeOf(review: Pick<PublicReview, "gradeLabel" | "grade"> | Pick<TutorReview, "gradeLabel" | "grade">, locale: string): string {
  if (review.gradeLabel) return review.gradeLabel;
  const names = review.grade ?? {};
  return names[locale] ?? names.en ?? Object.values(names)[0] ?? "";
}
