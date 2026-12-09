/**
 * What the exam screens show, from the API's flags and numbers alone. Nothing here says whether an answer is right.
 */
import { draftFrom, entryFor, isAnswered, type AnswerDraft } from '@/lib/quizzes/answers';
import type { QuestionType, QuizAnswer } from '@/lib/quizzes/types';

import type { SaveStatus } from './autosave';
import { fingerprint } from './fingerprint';
import type { ExamCard, ExamPage } from './types';

export const EXAM_STATE_LABEL = {
  SCHEDULED: 'mobile.exams.state.SCHEDULED',
  OPEN: 'mobile.exams.state.OPEN',
  CLOSED: 'mobile.exams.state.CLOSED',
} as const satisfies Record<ExamCard['state'], string>;

export const EXAM_ATTEMPT_LABEL = {
  NOT_STARTED: 'mobile.exams.attempt.NOT_STARTED',
  IN_PROGRESS: 'mobile.exams.attempt.IN_PROGRESS',
  SUBMITTED: 'mobile.exams.attempt.SUBMITTED',
} as const satisfies Record<ExamCard['attempt'], string>;

/** The buttons of a card: the card's own flags decide. */
export function examActions(card: Pick<ExamCard, 'canStart' | 'attempt' | 'state'>) {
  return {
    /** Start, or continue an attempt that is running. */
    open: card.canStart === true,
    resume: card.canStart === true && card.attempt === 'IN_PROGRESS',
    /** The attempt is over: the result and the released answers are the quiz engine's, asked where they are allowed. */
    over: card.attempt === 'SUBMITTED' || card.state === 'CLOSED',
  };
}

/** The attempt has ended for this card, so the device key is not needed any more. */
export const attemptEnded = (card: Pick<ExamCard, 'attempt' | 'state'>): boolean => card.attempt === 'SUBMITTED' || card.state === 'CLOSED';

export const SAVE_STATUS_LABEL = {
  idle: null,
  pending: 'family.quizzes.attempt.save.saving',
  saving: 'family.quizzes.attempt.save.saving',
  saved: 'mobile.exams.run.saved',
  retrying: 'mobile.exams.run.retrying',
  failed: 'family.quizzes.attempt.save.failed',
  closed: 'family.quizzes.attempt.save.closed',
  device: 'mobile.exams.run.deviceHeld',
} as const satisfies Record<SaveStatus, string | null>;

/** Something the student answered has not reached the school yet. */
export function hasUnsaved(status: SaveStatus): boolean {
  return status === 'pending' || status === 'saving' || status === 'retrying' || status === 'failed' || status === 'device';
}

/** While time is up and the API has not yet ended the attempt, it is asked again this often. */
export const ENDING_POLL_MS = 3000;
/** What is still waiting is sent when this little time is left. */
export const LAST_FLUSH_MS = 5000;

export type ExamWarning = 'five' | 'one' | 'up';
export const EXAM_WARNING_LABEL = {
  five: 'family.quizzes.attempt.warning.five',
  one: 'family.quizzes.attempt.warning.one',
  up: 'mobile.exams.run.timeUp',
} as const satisfies Record<ExamWarning, string>;

/** Whole minutes left, rounded up (for a screen reader: it hears the minute, not every second). */
export const minutesLeft = (ms: number): number => Math.max(0, Math.ceil(ms / 60_000));

// --- how an exam ended -------------------------------------------------------------------------------------------------------

/**
 * Why the paper is gone, as far as the phone knows: handed in; the time ran out; closed (the API takes no more answers and the
 * phone cannot say why); unavailable (404: cancelled, changed, no longer this student's); changed (the attempt is not this
 * screen's any more, `exam.attempt_changed`).
 */
export type ExamEndReason = 'submitted' | 'timeUp' | 'closed' | 'unavailable' | 'changed';

export const END_TEXT = {
  submitted: { title: 'mobile.exams.ended.submittedTitle', body: null },
  timeUp: { title: 'mobile.exams.ended.timeUpTitle', body: 'mobile.exams.ended.savedBody' },
  closed: { title: 'mobile.exams.ended.closedTitle', body: 'mobile.exams.ended.savedBody' },
  unavailable: { title: 'mobile.exams.ended.unavailableTitle', body: 'mobile.exams.ended.unavailableBody' },
  changed: { title: 'mobile.exams.ended.changedTitle', body: 'mobile.exams.ended.changedBody' },
} as const satisfies Record<ExamEndReason, { title: string; body: string | null }>;

/** The end after a refusal: "time is over" is said only when the server's clock says so. */
export function endAfterRefusal(unavailable: boolean, timeIsUp: boolean): ExamEndReason {
  if (unavailable) return 'unavailable';
  return timeIsUp ? 'timeUp' : 'closed';
}

/** The end the API's own session tells: ended by itself (the time ran out), else handed in. */
export const endOfSession = (session: { autoSubmitted?: boolean | undefined }): ExamEndReason => (session.autoSubmitted === true ? 'timeUp' : 'submitted');

/** The pages that hold any of these questions, among those that were read. */
export function pagesHolding(pages: Readonly<Record<number, { questions: readonly { id: string }[] }>>, questionIds: readonly string[]): number[] {
  const wanted = new Set(questionIds);
  return Object.entries(pages)
    .filter(([, page]) => page.questions.some((question) => wanted.has(question.id)))
    .map(([index]) => Number(index))
    .sort((a, b) => a - b);
}

/** What the school holds for every question of these pages; a question without an answer is there with none. */
export function schoolAnswers(pages: readonly ExamPage[]): Map<string, QuizAnswer | undefined> {
  return new Map(
    pages.flatMap((page) => {
      const saved = new Map(page.answers.map((entry) => [entry.questionId, entry.answer]));
      return page.questions.map((question) => [question.id, saved.get(question.id)] as const);
    }),
  );
}

/** The drafts after a look at the school's answers: a draft that differs shows the school's, one that says the same is left alone. */
export function followSchool(
  drafts: Readonly<Record<string, AnswerDraft>>,
  types: ReadonlyMap<string, QuestionType>,
  school: ReadonlyMap<string, QuizAnswer | undefined>,
): Record<string, AnswerDraft> {
  const next = { ...drafts };
  for (const [id, answer] of school) {
    const draft = drafts[id];
    const type = types.get(id);
    if (!type || (draft && fingerprint(entryFor(id, draft).answer) === fingerprint(answer))) continue;
    next[id] = draftFrom(type, answer);
  }
  return next;
}

// --- progress ----------------------------------------------------------------------------------------------------------------

/**
 * How many questions are answered in all. The API told how many were at the start; each page read tells which of its questions
 * were, so what changed since is counted from the drafts of the pages that are open.
 */
export function answeredTotal(baseline: number, initial: Readonly<Record<string, boolean>>, drafts: Readonly<Record<string, AnswerDraft>>, questionCount: number): number {
  let delta = 0;
  for (const [questionId, was] of Object.entries(initial)) {
    const now = isAnswered(drafts[questionId]);
    if (now && !was) delta += 1;
    if (!now && was) delta -= 1;
  }
  return Math.min(questionCount, Math.max(0, baseline + delta));
}

/** The segments of the progress bar: one per page up to this many, a plain bar beyond. */
export const MAX_SEGMENTS = 24;

export function segmentsFor(pageCount: number, page: number): { kind: 'segments'; states: ('done' | 'current' | 'todo')[] } | { kind: 'bar'; fraction: number } {
  if (pageCount <= MAX_SEGMENTS) {
    return { kind: 'segments', states: Array.from({ length: pageCount }, (_, index) => (index < page ? 'done' : index === page ? 'current' : 'todo')) };
  }
  return { kind: 'bar', fraction: pageCount <= 1 ? 1 : (page + 1) / pageCount };
}

/**
 * The server's time now, in milliseconds: the last answer's `serverTime` plus what the monotonic clock counted since. The signals
 * carry this estimate as their `clientTime`, so the phone's own date is never read.
 */
export const serverNowMs = (clock: { server: number; at: number }, now: number): number => clock.server + (now - clock.at);

/** Where the question numbers of a page start (1-based), from the API's page size. */
export const firstNumberOfPage = (page: number, questionsPerPage: number): number => page * questionsPerPage + 1;
