import type { components } from "@school/api-client";

type S = components["schemas"];

/** What a student receives before release: the card, the paper of a running attempt and the answer to a save. */
export type QuizCard = S["QuizCard"];
export type PaperAttempt = S["QuizAttemptPaper"];
export type PaperQuestion = S["QuizPaperQuestion"];
export type SavedAnswers = S["QuizSaved"];
export type AnswerEntry = S["QuizAnswerEntry"];
export type SaveRequest = S["QuizSaveRequest"];
/** What the API releases afterwards, on the review only. */
export type Review = S["QuizReview"];
export type ReviewQuestion = S["QuizReviewQuestion"];
