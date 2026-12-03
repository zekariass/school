import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { GradeEntry, QuestionRequest, QuizCreate, QuizUpdate } from "./types";

/** The teacher's calls. Several answers carry keys: those are read with `gcTime: 0` and never reach a student screen. */
export const QUIZ_PAGE = 20;

const api = () => getBrowserApi();

export const fetchQuizzes = async (schoolId: string, classId: string, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes", {
      params: { path: { schoolId, classId }, query: { cursor, limit: QUIZ_PAGE } },
    }),
  );

export const fetchQuiz = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}", { params: { path: { schoolId, classId, quizId } } }));

/** Creating carries an `Idempotency-Key` (the same while the same form is retried). */
export const createQuiz = async (schoolId: string, classId: string, body: QuizCreate, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes", {
      params: { path: { schoolId, classId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateQuiz = async (schoolId: string, classId: string, quizId: string, body: QuizUpdate) =>
  unwrap(await api().PATCH("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}", { params: { path: { schoolId, classId, quizId } }, body }));

export const deleteQuiz = async (schoolId: string, classId: string, quizId: string) =>
  ensureOk(await api().DELETE("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}", { params: { path: { schoolId, classId, quizId } } }));

export const putQuestions = async (schoolId: string, classId: string, quizId: string, questions: QuestionRequest[]) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/questions", {
      params: { path: { schoolId, classId, quizId } },
      body: { questions },
    }),
  );

export type QuizStep = "open" | "close" | "release-answers";

export async function stepQuiz(schoolId: string, classId: string, quizId: string, step: QuizStep) {
  const params = { path: { schoolId, classId, quizId } };
  switch (step) {
    case "open":
      return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/open", { params }));
    case "close":
      return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/close", { params }));
    case "release-answers":
      return unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/release-answers", { params }));
  }
}

export const fetchAttempts = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/attempts", { params: { path: { schoolId, classId, quizId } } }));

export const fetchAttempt = async (schoolId: string, classId: string, quizId: string, attemptId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/attempts/{attemptId}", {
      params: { path: { schoolId, classId, quizId, attemptId } },
    }),
  );

export const gradeAttempt = async (schoolId: string, classId: string, quizId: string, attemptId: string, grades: GradeEntry[], expectedVersion: number) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/attempts/{attemptId}/grades", {
      params: { path: { schoolId, classId, quizId, attemptId } },
      body: { grades, expectedVersion },
    }),
  );

export const transferResults = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/results/transfer", { params: { path: { schoolId, classId, quizId } } }));
