import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { AnswerEntry } from "@/lib/quizzes/student/types";

import type { ExamSignalEntry } from "./types";

/**
 * The student's own six calls. The device key and the access code travel in request bodies only. No `Idempotency-Key` (a start
 * resumes, a save has its sequence, a hand in is repeatable), and none of the answers is ever a query of the cache.
 */
export const EXAM_PAGE_SIZE = 20;
export const EXAM_GC_MS = 3 * 60_000;
const CALL_TIMEOUT_MS = 20_000;

export const fetchExamCapabilities = async (schoolId: string) =>
  unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/exams/capabilities", { params: { path: { schoolId } } }));

export const examKeys = {
  cards: (schoolId: string) => ["exams", schoolId, "cards"] as const,
  capabilities: (schoolId: string) => ["exams", schoolId, "capabilities"] as const,
};

const api = () => getBrowserApi();
const within = (ms = CALL_TIMEOUT_MS) => AbortSignal.timeout(ms);

export const fetchExamCards = async (schoolId: string, cursor?: string, limit = EXAM_PAGE_SIZE) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/exams", { params: { path: { schoolId }, query: { cursor, limit } } }));

/** `attemptId`: the attempt a screen already shows (a take-back); absent for a start from the introduction. */
export const startExam = async (schoolId: string, sittingId: string, deviceKey: string, accessCode: string | undefined, attemptId?: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/exams/{sittingId}/start", {
      params: { path: { schoolId, sittingId } },
      body: { deviceKey, ...(accessCode ? { accessCode } : {}), ...(attemptId ? { attemptId } : {}) },
      signal: within(),
    }),
  );

export const fetchExamPage = async (schoolId: string, sittingId: string, deviceKey: string, page: number) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/exams/{sittingId}/paper", {
      params: { path: { schoolId, sittingId } },
      body: { deviceKey, page },
      signal: within(),
    }),
  );

export const saveExamAnswers = async (
  schoolId: string,
  sittingId: string,
  deviceKey: string,
  attemptId: string,
  sequence: number,
  answers: AnswerEntry[],
  timeoutMs: number,
) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/exams/{sittingId}/answers", {
      params: { path: { schoolId, sittingId } },
      body: { deviceKey, attemptId, sequence, answers },
      signal: within(timeoutMs),
      // A save that is on its way when the page is left is still delivered where the browser allows it.
      keepalive: new TextEncoder().encode(JSON.stringify(answers)).length < 30_000,
    }),
  );

export const submitExam = async (schoolId: string, sittingId: string, deviceKey: string, attemptId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/exams/{sittingId}/submit", {
      params: { path: { schoolId, sittingId } },
      body: { deviceKey, attemptId },
      signal: within(),
    }),
  );

export const reportExamSignals = async (schoolId: string, sittingId: string, deviceKey: string, attemptId: string, signals: ExamSignalEntry[]) =>
  ensureOk(
    await api().POST("/api/v1/schools/{schoolId}/exams/{sittingId}/signals", {
      params: { path: { schoolId, sittingId } },
      body: { deviceKey, attemptId, signals },
      signal: within(),
      keepalive: true,
    }),
  );
