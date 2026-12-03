import type { components } from '@school/api-client';

type S = components['schemas'];

/** What a student receives before release: the card, the paper of a running attempt and the answer to a save. */
export type QuizCard = S['QuizCard'];
export type QuizCardPage = S['CursorPageQuizCard'];
export type PaperAttempt = S['QuizAttemptPaper'];
export type PaperQuestion = S['QuizPaperQuestion'];
export type QuestionType = PaperQuestion['type'];
export type QuizOption = S['QuizOption'];
export type QuizAnswer = S['QuizAnswer'];
export type AnswerEntry = S['QuizAnswerEntry'];
export type SaveRequest = S['QuizSaveRequest'];
export type SavedAnswers = S['QuizSaved'];
/** What the API releases afterwards, on the review only. */
export type Review = S['QuizReview'];
export type ReviewQuestion = S['QuizReviewQuestion'];
