/**
 * What the quiz screens offer, from the API's flags and statuses alone. Nothing here says whether an answer is right.
 */
import type { SaveStatus } from './autosave';
import type { QuizCard } from './types';

/** The buttons of a card: the card's own flags decide. */
export function cardActions(card: Pick<QuizCard, 'inProgressAttemptId' | 'canStart' | 'reviewAvailable' | 'resultsPublished'>) {
  return {
    continueAttemptId: card.inProgressAttemptId ?? null,
    start: card.canStart === true,
    review: card.reviewAvailable === true,
    results: card.resultsPublished === true,
  };
}

/** A guardian only reads: never a start or continue button, whatever the card carries. */
export function guardianCardActions(card: Pick<QuizCard, 'reviewAvailable' | 'resultsPublished'>) {
  return { review: card.reviewAvailable === true, results: card.resultsPublished === true };
}

/** Something the student answered has not reached the school yet. */
export function hasUnsaved(status: SaveStatus): boolean {
  return status === 'pending' || status === 'saving' || status === 'retrying' || status === 'failed';
}

/** While time is up and the API has not yet ended the attempt, it is asked again this often. */
export const ENDING_POLL_MS = 3000;
/** What is still waiting is sent when this little time is left. */
export const LAST_FLUSH_MS = 5000;

export const SAVE_STATUS_LABEL = {
  idle: null,
  pending: 'family.quizzes.attempt.save.saving',
  saving: 'family.quizzes.attempt.save.saving',
  saved: 'family.quizzes.attempt.save.saved',
  retrying: 'family.quizzes.attempt.save.retrying',
  failed: 'family.quizzes.attempt.save.failed',
  closed: 'family.quizzes.attempt.save.closed',
} as const satisfies Record<SaveStatus, string | null>;

export const CARD_STATE_LABEL = {
  NOT_OPEN: 'family.quizzes.state.NOT_OPEN',
  OPEN: 'family.quizzes.state.OPEN',
  CLOSED: 'family.quizzes.state.CLOSED',
} as const satisfies Record<QuizCard['state'], string>;

export const WARNING_LABEL = {
  five: 'family.quizzes.attempt.warning.five',
  one: 'family.quizzes.attempt.warning.one',
  up: 'family.quizzes.attempt.warning.up',
} as const;
