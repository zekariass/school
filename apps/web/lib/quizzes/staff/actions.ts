import type { QuizDetail } from "./types";

/**
 * Which steps a quiz's screen offers, from its state and from `canWrite` of its gradebook column (the quiz answer itself
 * carries no such flag). The API checks each step again. Pure.
 */
export interface QuizActions {
  /** Settings, questions and deleting: a draft only. */
  edit: boolean;
  give: boolean;
  close: boolean;
  releaseAnswers: boolean;
  grade: boolean;
  transfer: boolean;
}

export function quizActions(
  quiz: Pick<QuizDetail, "status" | "closed" | "answersRelease" | "answersReleased" | "assessmentStatus">,
  canWrite: boolean,
): QuizActions {
  const draft = quiz.status === "DRAFT";
  const given = quiz.status === "PUBLISHED";
  const marksOpen = quiz.assessmentStatus !== "PUBLISHED";
  return {
    edit: canWrite && draft,
    give: canWrite && draft,
    close: canWrite && given && !quiz.closed,
    releaseAnswers: canWrite && given && quiz.closed && quiz.answersRelease === "MANUAL" && !quiz.answersReleased,
    grade: canWrite && given && marksOpen,
    transfer: canWrite && given && quiz.closed && marksOpen,
  };
}
