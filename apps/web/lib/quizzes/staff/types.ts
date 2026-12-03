import type { components } from "@school/api-client";

type S = components["schemas"];

/** The teacher's side. It carries answer keys: nothing here is for a student screen. */
export type QuizSummary = S["QuizSummary"];
export type QuizDetail = S["QuizDetail"];
export type QuizQuestion = S["QuizQuestionDetail"];
export type AnswerKey = S["QuizAnswerKey"];
export type QuizCreate = S["QuizRequest"];
export type QuizUpdate = S["QuizUpdateRequest"];
export type QuestionRequest = S["QuizQuestionRequest"];
export type AttemptSummary = S["QuizAttemptSummary"];
export type AttemptDetail = S["QuizAttemptDetail"];
export type AttemptAnswer = S["QuizAttemptAnswerDetail"];
export type GradeEntry = S["QuizGradeEntry"];
export type TransferResult = S["QuizTransferResult"];
export type ScoringPolicy = QuizDetail["scoringPolicy"];
export type AnswersRelease = QuizDetail["answersRelease"];
