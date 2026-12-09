import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, ensureOk, unwrap } from "@/lib/api-error";
import type { AccommodationRequest, Sitting, SittingRequest } from "./types";

/**
 * The sitting of a quiz as an online exam (M42). The access code is returned once by `newAccessCode`: it is never cached,
 * stored or sent with an `Idempotency-Key` (the API forbids it).
 */
const api = () => getBrowserApi();

export const fetchQuizExamCapabilities = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/capabilities", { params: { path: { schoolId, classId, quizId } } }));

/** `null` when the quiz has no sitting. Every other refusal (the feature off, no right) is thrown. */
export async function fetchSitting(schoolId: string, classId: string, quizId: string): Promise<Sitting | null> {
  try {
    return unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting", { params: { path: { schoolId, classId, quizId } } }));
  } catch (error) {
    if (error instanceof ApiRequestError && error.status === 404 && error.problem?.code === "exam.sitting_not_found") return null;
    throw error;
  }
}

export const scheduleSitting = async (schoolId: string, classId: string, quizId: string, body: SittingRequest, key: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting", {
      params: { path: { schoolId, classId, quizId } },
      headers: { "Idempotency-Key": key },
      body,
    }),
  );

export const updateSitting = async (schoolId: string, classId: string, quizId: string, body: SittingRequest) =>
  unwrap(await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting", { params: { path: { schoolId, classId, quizId } }, body }));

export const cancelSitting = async (schoolId: string, classId: string, quizId: string) =>
  ensureOk(await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/cancel", { params: { path: { schoolId, classId, quizId } } }));

export const newAccessCode = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/access-code", { params: { path: { schoolId, classId, quizId } } }),
  );

export const removeAccessCode = async (schoolId: string, classId: string, quizId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/access-code", { params: { path: { schoolId, classId, quizId } } }),
  );

export const fetchAccommodations = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/accommodations", { params: { path: { schoolId, classId, quizId } } }),
  );

export const putAccommodation = async (schoolId: string, classId: string, quizId: string, studentId: string, body: AccommodationRequest) =>
  unwrap(
    await api().PUT("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/accommodations/{studentId}", {
      params: { path: { schoolId, classId, quizId, studentId } },
      body,
    }),
  );

export const removeAccommodation = async (schoolId: string, classId: string, quizId: string, studentId: string) =>
  ensureOk(
    await api().DELETE("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/accommodations/{studentId}", {
      params: { path: { schoolId, classId, quizId, studentId } },
    }),
  );

export const fetchLiveStatus = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/status", { params: { path: { schoolId, classId, quizId } } }));

export const fetchTimeline = async (schoolId: string, classId: string, quizId: string, attemptId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/attempts/{attemptId}/signals", {
      params: { path: { schoolId, classId, quizId, attemptId } },
    }),
  );

export const fetchGradingQueue = async (schoolId: string, classId: string, quizId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/classes/{classId}/quizzes/{quizId}/sitting/grading-queue", { params: { path: { schoolId, classId, quizId } } }),
  );
