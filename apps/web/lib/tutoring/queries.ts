/**
 * The calls of the tutor marketplace for families (M44w): saved tutors, learners ("My children") and bookable slots, and for
 * tutors their services and days off. Thin typed functions over the generated client, so a change of the API touches one
 * file. Everything a family reads here is personal (a child's first name and age, the tutors a family follows): it lives in
 * TanStack memory only, briefly (`TUTORING_GC_MS`), under keys that hold ids and numbers, never in storage, an address, a
 * title, a toast or a log.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { LearnerCreate, LearnerUpdate, ServiceCreate, ServiceUpdate, TimeOffRequest } from "./types";

/** How long a family's marketplace data stays in memory after the screen is left (three minutes). */
export const TUTORING_GC_MS = 3 * 60_000;
/** A child's first name, age and grade leave memory after a minute once the screen is left. */
export const LEARNERS_GC_MS = 60_000;
/** Slots change when somebody books: a week of them is asked again after a minute, and never on its own (the API counts the calls). */
export const SLOTS_STALE_MS = 60_000;
/** Learners and saved tutors are the family's own: shown again without asking for a minute. */
export const OWN_STALE_MS = 60_000;
/** The page size of the saved list. */
export const SAVED_PAGE = 20;

export const tgk = {
  root: ["tutoring"] as const,
  saved: ["tutoring", "saved"] as const,
  learners: ["tutoring", "learners"] as const,
  slots: (tutorId: string, serviceId: string, duration: number, from: string) => ["tutoring", "slots", tutorId, serviceId, duration, from] as const,
  services: ["tutors", "me", "services"] as const,
  timeOff: ["tutors", "me", "time-off"] as const,
};

const api = () => getBrowserApi();

// --- saved tutors ----------------------------------------------------------------------------------------------------

export async function fetchSavedTutors(cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutoring/saved-tutors", { params: { query: { cursor, limit: SAVED_PAGE } } }));
}

export async function saveTutor(tutorId: string) {
  ensureOk(await api().PUT("/api/v1/tutoring/saved-tutors/{tutorId}", { params: { path: { tutorId } } }));
}

export async function unsaveTutor(tutorId: string) {
  ensureOk(await api().DELETE("/api/v1/tutoring/saved-tutors/{tutorId}", { params: { path: { tutorId } } }));
}

// --- learners ------------------------------------------------------------------------------------------------------------

export const fetchLearners = async () => unwrap(await api().GET("/api/v1/tutoring/learners"));

export async function createLearner(body: LearnerCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/learners", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function updateLearner(learnerId: string, body: LearnerUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutoring/learners/{learnerId}", { params: { path: { learnerId } }, body }));
}

export async function deleteLearner(learnerId: string) {
  ensureOk(await api().DELETE("/api/v1/tutoring/learners/{learnerId}", { params: { path: { learnerId } } }));
}

// --- bookable slots ------------------------------------------------------------------------------------------------------

export async function fetchSlots(tutorId: string, serviceId: string, query: { duration: number; from: string; to: string }) {
  return unwrap(
    await api().GET("/api/v1/tutor-directory/tutors/{tutorId}/services/{serviceId}/slots", {
      params: { path: { tutorId, serviceId }, query },
    }),
  );
}

// --- the tutor's services and days off ---------------------------------------------------------------------------------

export const fetchMyServices = async () => unwrap(await api().GET("/api/v1/tutors/me/services"));

export async function createService(body: ServiceCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutors/me/services", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function updateService(serviceId: string, body: ServiceUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutors/me/services/{serviceId}", { params: { path: { serviceId } }, body }));
}

export async function pauseService(serviceId: string) {
  return unwrap(await api().POST("/api/v1/tutors/me/services/{serviceId}/pause", { params: { path: { serviceId } } }));
}

export async function resumeService(serviceId: string) {
  return unwrap(await api().POST("/api/v1/tutors/me/services/{serviceId}/resume", { params: { path: { serviceId } } }));
}

export async function deleteService(serviceId: string) {
  ensureOk(await api().DELETE("/api/v1/tutors/me/services/{serviceId}", { params: { path: { serviceId } } }));
}

export const fetchMyTimeOff = async () => unwrap(await api().GET("/api/v1/tutors/me/availability/exceptions"));

export async function addTimeOff(body: TimeOffRequest, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutors/me/availability/exceptions", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function deleteTimeOff(exceptionId: string) {
  ensureOk(await api().DELETE("/api/v1/tutors/me/availability/exceptions/{exceptionId}", { params: { path: { exceptionId } } }));
}
