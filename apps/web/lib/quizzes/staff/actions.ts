import type { QuizDetail } from "./types";

/**
 * Which steps a quiz's screen offers, from its state and from the quiz's own `canWrite`. Never the gradebook column's flag:
 * that one is false while the quiz is being taken, which is when it is closed and its essays are marked. The API checks each
 * step again. Pure.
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
  quiz: Pick<QuizDetail, "status" | "closed" | "answersRelease" | "answersReleased" | "assessmentStatus" | "canWrite">,
): QuizActions {
  const { canWrite } = quiz;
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
