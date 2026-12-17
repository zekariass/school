import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import { QUIZ_CARDS_PAGE_SIZE } from './keys';
import type { PaperAttempt, QuizCardPage, Review, SaveRequest, SavedAnswers } from './types';

/**
 * The family calls (the student's own; a guardian reads the list and the review by naming the child), and only those: nothing of the teacher's side (which carries answer keys) is ever asked from the
 * phone. `fetchReview` is the one released read; the API refuses it until the answers are released.
 */

export const fetchQuizCards = (schoolId: string, cursor?: string, studentId?: string): Promise<QuizCardPage> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/quizzes', { params: { path: { schoolId }, query: { limit: QUIZ_CARDS_PAGE_SIZE, ...(cursor ? { cursor } : {}), ...(studentId ? { studentId } : {}) } } })),
  );

/** `clientOpId` makes a retry of the same start return the same attempt (no `Idempotency-Key`). */
export const startAttempt = (schoolId: string, quizId: string, clientOpId: string): Promise<PaperAttempt> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts', { params: { path: { schoolId, quizId } }, body: { clientOpId } })));

export const fetchPaper = (schoolId: string, quizId: string, attemptId: string): Promise<PaperAttempt> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts/{attemptId}', { params: { path: { schoolId, quizId, attemptId } } })));

export const saveAnswers = (schoolId: string, quizId: string, attemptId: string, body: SaveRequest): Promise<SavedAnswers> =>
  request(async () =>
    unwrap(await api.PUT('/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts/{attemptId}/answers', { params: { path: { schoolId, quizId, attemptId } }, body })),
  );

export const submitAttempt = (schoolId: string, quizId: string, attemptId: string): Promise<PaperAttempt> =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts/{attemptId}/submit', { params: { path: { schoolId, quizId, attemptId } } })));

/** Every successful read is recorded by the API: asked only when the page is opened. A guardian names the child. */
export const fetchReview = (schoolId: string, quizId: string, studentId?: string): Promise<Review> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/quizzes/{quizId}/review', { params: { path: { schoolId, quizId }, query: studentId ? { studentId } : {} } })),
  );
