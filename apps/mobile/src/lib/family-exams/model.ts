import type { components } from '@school/api-client';

type S = components['schemas'];

/** A guardian's card of a child's online exam: facts and two flags, never a question, a solution, a code or a mark. */
export type FamilyExamCard = S['FamilyExamCard'];
export type FamilyExamPage = S['CursorPageFamilyExamCard'];

/** Exams still to come or open now, soonest first; exams that are over, latest first. The grouping follows the API's own `state`. */
export function splitExams<T extends Pick<FamilyExamCard, 'state' | 'opensAt'>>(cards: readonly T[]): { upcoming: T[]; past: T[] } {
  const byOpening = (a: T, b: T) => Date.parse(a.opensAt) - Date.parse(b.opensAt);
  return {
    upcoming: cards.filter((card) => card.state !== 'CLOSED').sort(byOpening),
    past: cards.filter((card) => card.state === 'CLOSED').sort((a, b) => byOpening(b, a)),
  };
}

/** Where the child stands. An exam that is over and was never started was missed. */
export type AttemptNote = 'NOT_STARTED' | 'STARTED' | 'HANDED_IN' | 'MISSED';

export function attemptNote(card: Pick<FamilyExamCard, 'attempt' | 'state'>): AttemptNote {
  if (card.attempt === 'NOT_STARTED') return card.state === 'CLOSED' ? 'MISSED' : 'NOT_STARTED';
  return card.attempt;
}

/** The catalog keys of the notes and states, written out so the catalog test finds them. */
export const ATTEMPT_NOTE_LABEL = {
  NOT_STARTED: 'mobile.familyExams.attempt.notStarted',
  STARTED: 'mobile.familyExams.attempt.started',
  HANDED_IN: 'mobile.familyExams.attempt.handedIn',
  MISSED: 'mobile.familyExams.attempt.missed',
} as const satisfies Record<AttemptNote, string>;

export const EXAM_STATE_LABEL = {
  SCHEDULED: 'mobile.familyExams.state.scheduled',
  OPEN: 'mobile.familyExams.state.open',
  CLOSED: 'mobile.familyExams.state.closed',
} as const satisfies Record<FamilyExamCard['state'], string>;

/** The buttons of a card follow the API's flags: nothing is derived from a role or a date. */
export function familyExamActions(card: Pick<FamilyExamCard, 'resultsPublished' | 'reviewAvailable'>): { results: boolean; review: boolean } {
  return { results: card.resultsPublished, review: card.reviewAvailable };
}
