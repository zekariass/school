import { isRating } from './rules';
import { RATINGS, type Rating } from './types';

/**
 * The logic of the star picker (a radio group of five), kept pure so it can be tested: which stars are full, which radio is
 * checked, what choosing does, and how big each target is. The picker never clears a choice (a rating is required), so choosing
 * the chosen star again keeps it.
 */
export interface StarState {
  rating: Rating;
  /** Exactly one radio is checked: the chosen rating. */
  checked: boolean;
  /** Stars up to the chosen one are drawn full (a shape as well as a colour: the filled and the outline star differ). */
  filled: boolean;
}

export function starStates(value: number | undefined): StarState[] {
  const chosen = isRating(value) ? value : undefined;
  return RATINGS.map((rating) => ({ rating, checked: chosen === rating, filled: chosen !== undefined && rating <= chosen }));
}

/** Choosing a star: a valid rating replaces the choice; anything else leaves it as it was. */
export function chooseRating(current: Rating | undefined, next: unknown): Rating | undefined {
  return isRating(next) ? next : current;
}

/** The smallest a star's touch target may be (points): the platform's 44. */
export const STAR_TARGET_MIN = 44;

export function starTarget(minTouchTarget: number): number {
  return Math.max(STAR_TARGET_MIN, minTouchTarget);
}

/** Five targets and four gaps must fit in a row on the narrowest phones (320 pt wide with 20 pt margins) without wrapping. */
export function pickerRowWidth(target: number, gap: number): number {
  return RATINGS.length * target + (RATINGS.length - 1) * gap;
}
