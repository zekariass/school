import { parseDecimal } from "../number";
import type { QuestionType, QuizAnswer } from "../types";

/**
 * What the student has put into one question, in component state only. `numberText` keeps what was typed for a numeric
 * question while it is not (yet) a number. Pure: nothing here says whether an answer is right.
 */
export interface AnswerDraft {
  answer: QuizAnswer;
  numberText?: string;
}

export const MAX_SHORT_TEXT = 500;
export const MAX_ESSAY = 10_000;

export function draftFrom(type: QuestionType, saved: QuizAnswer | undefined): AnswerDraft {
  const answer = saved ?? {};
  return type === "NUMERIC" ? { answer, numberText: answer.number === undefined || answer.number === null ? "" : String(answer.number) } : { answer };
}

export function draftsFrom(
  questions: readonly { id: string; type: QuestionType }[],
  saved: readonly { questionId: string; answer: QuizAnswer }[],
): Record<string, AnswerDraft> {
  const byQuestion = new Map(saved.map((s) => [s.questionId, s.answer]));
  return Object.fromEntries(questions.map((q) => [q.id, draftFrom(q.type, byQuestion.get(q.id))]));
}

/** The numeric question's draft after a keystroke; `invalid` when it is neither empty nor a number the API takes. */
export function numericDraft(text: string): { draft: AnswerDraft; invalid: boolean } {
  if (text.trim() === "") return { draft: { answer: {}, numberText: text }, invalid: false };
  const number = parseDecimal(text, 6);
  return number === null ? { draft: { answer: {}, numberText: text }, invalid: true } : { draft: { answer: { number }, numberText: text }, invalid: false };
}

export function isAnswered(draft: AnswerDraft | undefined): boolean {
  const a = draft?.answer;
  if (!a) return false;
  return (
    !!a.optionId ||
    (a.optionIds?.length ?? 0) > 0 ||
    a.value === true ||
    a.value === false ||
    !!a.text?.trim() ||
    typeof a.number === "number" ||
    (a.pairs?.length ?? 0) > 0 ||
    (a.order?.length ?? 0) > 0
  );
}

/** The entry to save: an answer, or no `answer` at all, which clears the question. */
export function entryFor(questionId: string, draft: AnswerDraft): { questionId: string; answer?: QuizAnswer } {
  return isAnswered(draft) ? { questionId, answer: draft.answer } : { questionId };
}

export function toggleOption(answer: QuizAnswer, optionId: string, on: boolean): QuizAnswer {
  const rest = (answer.optionIds ?? []).filter((id) => id !== optionId);
  const optionIds = on ? [...rest, optionId] : rest;
  return optionIds.length ? { optionIds } : {};
}

export function matchLeft(answer: QuizAnswer, leftId: string, rightId: string): QuizAnswer {
  const rest = (answer.pairs ?? []).filter((p) => p.leftId !== leftId);
  const pairs = rightId ? [...rest, { leftId, rightId }] : rest;
  return pairs.length ? { pairs } : {};
}

/** The order shown: the student's own once they have one, else the paper's. */
export function shownOrder(answer: QuizAnswer, optionIds: readonly string[]): string[] {
  const chosen = (answer.order ?? []).filter((id) => optionIds.includes(id));
  return [...chosen, ...optionIds.filter((id) => !chosen.includes(id))];
}
