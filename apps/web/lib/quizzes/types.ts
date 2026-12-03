import type { components } from "@school/api-client";

type S = components["schemas"];

/** Value types both sides share: an option is an id and a text, an answer is what somebody wrote. Neither says what is right. */
export type QuestionType = S["QuizPaperQuestion"]["type"];
export type QuizOption = S["QuizOption"];
export type QuizAnswer = S["QuizAnswer"];

export const QUESTION_TYPES: readonly QuestionType[] = ["SINGLE_CHOICE", "MULTI_CHOICE", "TRUE_FALSE", "SHORT_TEXT", "NUMERIC", "ESSAY", "MATCHING", "ORDERING"];
