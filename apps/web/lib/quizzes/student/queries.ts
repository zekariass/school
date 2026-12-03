import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { SaveRequest } from "./types";

/** The student's own calls. Nothing of the staff side is asked from here. */
export const QUIZ_CARDS_PAGE = 20;

const api = () => getBrowserApi();

export const fetchQuizCards = async (schoolId: string, cursor?: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/quizzes", { params: { path: { schoolId }, query: { cursor, limit: QUIZ_CARDS_PAGE } } }));

/** `clientOpId` makes a retry of the same start return the same attempt (no `Idempotency-Key`). */
export const startAttempt = async (schoolId: string, quizId: string, clientOpId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts", { params: { path: { schoolId, quizId } }, body: { clientOpId } }));

/** The attempt, with the moment it arrived on the monotonic clock (the countdown runs from the server's `serverTime`). */
export const fetchPaper = async (schoolId: string, quizId: string, attemptId: string) => {
  const attempt = unwrap(
    await api().GET("/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts/{attemptId}", { params: { path: { schoolId, quizId, attemptId } } }),
  );
  return { attempt, receivedAt: performance.now() };
};

export const saveAnswers = async (schoolId: string, quizId: string, attemptId: string, body: SaveRequest) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts/{attemptId}/answers", { params: { path: { schoolId, quizId, attemptId } }, body }),
  );

export const submitAttempt = async (schoolId: string, quizId: string, attemptId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/quizzes/{quizId}/attempts/{attemptId}/submit", { params: { path: { schoolId, quizId, attemptId } } }),
  );

/** Every successful read is recorded by the API: asked only when the student opens the page. */
export const fetchReview = async (schoolId: string, quizId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/quizzes/{quizId}/review", { params: { path: { schoolId, quizId } } }));
