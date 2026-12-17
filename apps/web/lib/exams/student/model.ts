import { isAnswered, type AnswerDraft } from "@/lib/quizzes/student/answers";

import type { ExamCard } from "./types";

/** What the student's exam screens show, from the API's flags and numbers alone. Nothing here says whether an answer is right. */

/** The buttons of a card: the card's own flags decide. */
export function examActions(card: Pick<ExamCard, "canStart" | "attempt" | "state">) {
  return {
    /** Start, or continue an attempt that is running. */
    open: card.canStart === true,
    resume: card.canStart === true && card.attempt === "IN_PROGRESS",
    /** The attempt or the window is over. */
    over: card.attempt === "SUBMITTED" || card.state === "CLOSED",
  };
}

/** The longest grace an exam may have: past the deadline by more than this, no answer is taken. */
export const MAX_GRACE_MS = 60_000;

/** While time is up and the API has not yet ended the attempt, it is asked again this often. */
export const ENDING_POLL_MS = 3000;
/** The same while signed out, where the API cannot say. */
export const SIGNED_OUT_POLL_MS = 15_000;
/** What is still waiting is sent when this little time is left. */
export const LAST_FLUSH_MS = 5000;

const REQUEST_TIMEOUT_MS = 20_000;
const MIN_TIMEOUT_MS = 2000;
/** A save is given up this long before the deadline, so that its retry is still in time. */
const TIMEOUT_MARGIN_MS = 2000;

/**
 * How long a save may stay unanswered before it counts as lost and is sent again: short of the time left, so that a hanging
 * request cannot hold back the retry until after the deadline.
 */
export const requestTimeoutMs = (leftMs: number | null): number =>
  leftMs === null ? REQUEST_TIMEOUT_MS : Math.min(REQUEST_TIMEOUT_MS, Math.max(MIN_TIMEOUT_MS, leftMs - TIMEOUT_MARGIN_MS));

/**
 * Why the paper is gone, as far as this page knows: handed in; the time ran out; closed (the API takes no more answers and the
 * page cannot say why); unavailable (404: cancelled, changed, no longer this student's); signIn (somebody else is signed in in
 * this browser).
 */
export type ExamEndReason = "submitted" | "timeUp" | "closed" | "unavailable" | "signIn";

/** The end after a refusal: "time is over" is said only when the server's clock says so. */
export function endAfterRefusal(unavailable: boolean, timeIsUp: boolean): ExamEndReason {
  if (unavailable) return "unavailable";
  return timeIsUp ? "timeUp" : "closed";
}

/** The end the API's own session tells: ended by itself (the time ran out), else handed in. */
export const endOfSession = (session: { autoSubmitted?: boolean | undefined }): ExamEndReason => (session.autoSubmitted === true ? "timeUp" : "submitted");

/** The pages that hold any of these questions, among those that were read. */
export function pagesHolding(pages: Readonly<Record<number, { questions: readonly { id: string }[] }>>, questionIds: readonly string[]): number[] {
  const wanted = new Set(questionIds);
  return Object.entries(pages)
    .filter(([, page]) => page.questions.some((question) => wanted.has(question.id)))
    .map(([index]) => Number(index))
    .sort((a, b) => a - b);
}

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

/** The server's time now: the last answer's `serverTime` plus what the monotonic clock counted since. */
export const serverNowMs = (clock: { server: number; at: number }, now: number): number => clock.server + (now - clock.at);
