/**
 * Pure rules of "My children" (M44). A learner is the adult themself (SELF), a child the adult is linked to through a school (LINKED:
 * read only, never edited here) or a child the adult added (OWN: first name, birth month and year, grade: nothing else). Validation
 * here only saves a round trip: the API checks everything again and its problem is shown as it is. Nothing in this file touches
 * storage, a route or a log. The same rules as the web's `lib/tutoring/learners.ts`.
 */
import type { Learner, LearnerCreate, LearnerUpdate } from './types';

export const FIRST_NAME_MAX = 40;
/** At most this many learners per adult (the API's limit, shown before the form is offered). */
export const LEARNERS_MAX = 10;
/** A child added here is plausibly this young at most: an earlier year is more likely a typing slip. */
export const BIRTH_YEAR_SPAN = 25;

export interface LearnerDraft {
  firstName: string;
  /** "1" to "12", or empty. */
  birthMonth: string;
  /** Four digits. */
  birthYear: string;
  /** A curriculum level id, or empty for "not set". */
  gradeLevelId: string;
}

export const EMPTY_LEARNER: LearnerDraft = { firstName: '', birthMonth: '', birthYear: '', gradeLevelId: '' };

export type LearnerField = 'firstName' | 'birthMonth' | 'birthYear';
export type LearnerProblem = 'nameRequired' | 'nameLong' | 'monthInvalid' | 'yearInvalid' | 'future';
export type LearnerProblems = Partial<Record<LearnerField, LearnerProblem>>;

/** `now` is passed in (the school's or person's clock), so the rule is testable and never reads the device's date by itself. */
export function learnerProblems(draft: LearnerDraft, now: { year: number; month: number }): LearnerProblems {
  const problems: LearnerProblems = {};
  const name = draft.firstName.trim();
  if (name === '') problems.firstName = 'nameRequired';
  else if ([...name].length > FIRST_NAME_MAX) problems.firstName = 'nameLong';
  const month = Number(draft.birthMonth);
  if (!/^\d{1,2}$/.test(draft.birthMonth.trim()) || month < 1 || month > 12) problems.birthMonth = 'monthInvalid';
  const year = Number(draft.birthYear);
  if (!/^\d{4}$/.test(draft.birthYear.trim()) || year > now.year || year < now.year - BIRTH_YEAR_SPAN) problems.birthYear = 'yearInvalid';
  else if (!problems.birthMonth && year === now.year && month > now.month) problems.birthMonth = 'future';
  return problems;
}

export const hasProblems = (problems: LearnerProblems): boolean => Object.keys(problems).length > 0;

/** The body that adds a child. Only what the person typed: no surname, no school, no contact (the form has no field for them). */
export function createBody(draft: LearnerDraft): LearnerCreate {
  return {
    kind: 'OWN',
    firstName: draft.firstName.trim(),
    birthMonth: Number(draft.birthMonth),
    birthYear: Number(draft.birthYear),
    ...(draft.gradeLevelId ? { gradeLevelId: draft.gradeLevelId } : {}),
  };
}

export function draftOf(learner: Learner): LearnerDraft {
  return {
    firstName: learner.firstName ?? '',
    birthMonth: learner.birthMonth !== undefined ? String(learner.birthMonth) : '',
    birthYear: learner.birthYear !== undefined ? String(learner.birthYear) : '',
    gradeLevelId: learner.grade?.id ?? '',
  };
}

/** The change of an edit: only the fields that differ (a removed grade is `clearGradeLevel`). Null when nothing changed. */
export function updateBody(draft: LearnerDraft, original: Learner): LearnerUpdate | null {
  const before = draftOf(original);
  const body: LearnerUpdate = {};
  if (draft.firstName.trim() !== before.firstName) body.firstName = draft.firstName.trim();
  if (draft.birthMonth.trim() !== before.birthMonth) body.birthMonth = Number(draft.birthMonth);
  if (draft.birthYear.trim() !== before.birthYear) body.birthYear = Number(draft.birthYear);
  if (draft.gradeLevelId !== before.gradeLevelId) {
    if (draft.gradeLevelId) body.gradeLevelId = draft.gradeLevelId;
    else body.clearGradeLevel = true;
  }
  return Object.keys(body).length > 0 ? body : null;
}

export interface LearnerGroups {
  self: Learner[];
  linked: Learner[];
  own: Learner[];
}

/** The list as the API sent it, split by kind; the order inside a kind is the API's. */
export function splitLearners(list: readonly Learner[] | undefined): LearnerGroups {
  const groups: LearnerGroups = { self: [], linked: [], own: [] };
  for (const learner of list ?? []) {
    if (learner.kind === 'SELF') groups.self.push(learner);
    else if (learner.kind === 'LINKED') groups.linked.push(learner);
    else if (learner.kind === 'OWN') groups.own.push(learner);
  }
  return groups;
}

/** Whether the person may add another child: below the limit (the API refuses beyond it all the same). */
export const mayAddLearner = (list: readonly Learner[] | undefined): boolean => (list ?? []).length < LEARNERS_MAX;

/** Only a child the adult added can be edited here; a linked child belongs to the school's records. */
export const mayChangeLearner = (learner: Pick<Learner, 'kind'>): boolean => learner.kind === 'OWN';

/** A linked child cannot be removed here (the link is the school's); the adult's own entry and an added child can. */
export const mayDeleteLearner = (learner: Pick<Learner, 'kind'>): boolean => learner.kind === 'OWN' || learner.kind === 'SELF';

/** The Gregorian month names for the month choice (the API takes the Gregorian month); the number when the runtime cannot name it. */
export function monthNames(locale: string): { value: string; label: string }[] {
  return Array.from({ length: 12 }, (_, index) => {
    let label = String(index + 1);
    try {
      label = new Intl.DateTimeFormat(locale, { month: 'long', timeZone: 'UTC' }).format(new Date(Date.UTC(2024, index, 15)));
    } catch {
      // the number stays
    }
    return { value: String(index + 1), label };
  });
}
