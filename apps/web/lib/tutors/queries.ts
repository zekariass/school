/**
 * Tutor onboarding and its review (M25). A tutor's profile, qualifications and identity documents, and a reviewer's
 * reads of them, are personal: they live in TanStack memory only, briefly (`TUTOR_GC_MS`; review reads `gcTime` 0), and
 * never in storage, an address, a title, a toast or a log. Keys hold ids and filters only.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type {
  ClassReviewDecision,
  QueueStatus,
  TutorAvailabilitySlot,
  TutorDirectorySettingsUpdate,
  TutorItemDecision,
  TutorListingDecision,
  TutorLocationEntry,
  TutorProfileCreate,
  TutorProfileUpdate,
  TutorQualificationRequest,
  TutorQualificationUpdate,
  TutorRequestDecision,
  TutorSubjectDetails,
  TutorLanguage,
  ReasonCode,
} from "./types";

/** How long the tutor's own data stays in memory after the screen is left (three minutes). */
export const TUTOR_GC_MS = 3 * 60_000;
/** How long a reviewer's lists stay in memory after the screen is left (one minute). */
export const REVIEW_LIST_GC_MS = 60_000;
/** The page size of the review lists ("Load more"). */
export const REVIEW_PAGE = 20;

export const tk = {
  capabilities: ["tutors", "capabilities"] as const,
  profile: ["tutors", "me"] as const,
  verification: ["tutors", "me", "verification"] as const,
  preview: ["tutors", "me", "directory-preview"] as const,
  languages: ["tutors", "reference", "languages"] as const,
  queue: (status: QueueStatus) => ["tutors", "review", "queue", status] as const,
  queueAll: ["tutors", "review", "queue"] as const,
  detail: (requestId: string) => ["tutors", "review", "request", requestId] as const,
  listings: ["tutors", "review", "listings"] as const,
  classReviews: ["tutors", "review", "classes"] as const,
};

const api = () => getBrowserApi();

// --- the tutor's own side ------------------------------------------------------------------------------------------

export const fetchCapabilities = async () => unwrap(await api().GET("/api/v1/tutors/capabilities"));
export const fetchProfile = async () => unwrap(await api().GET("/api/v1/tutors/me"));
export const fetchVerification = async () => unwrap(await api().GET("/api/v1/tutors/me/verification"));
export const fetchLanguages = async () => unwrap(await api().GET("/api/v1/reference/languages"));

export async function createProfile(body: TutorProfileCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutors/me", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function updateProfile(body: TutorProfileUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutors/me", { body }));
}

export async function replaceSubjects(subjects: string[]) {
  return unwrap(await api().PUT("/api/v1/tutors/me/subjects", { body: { subjects } }));
}

export async function replaceLanguages(languages: TutorLanguage[]) {
  return unwrap(await api().PUT("/api/v1/tutors/me/languages", { body: { languages } }));
}

export async function addQualification(body: TutorQualificationRequest, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutors/me/qualifications", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function updateQualification(qualificationId: string, body: TutorQualificationUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutors/me/qualifications/{qualificationId}", { params: { path: { qualificationId } }, body }));
}

export async function deleteQualification(qualificationId: string) {
  ensureOk(await api().DELETE("/api/v1/tutors/me/qualifications/{qualificationId}", { params: { path: { qualificationId } } }));
}

export async function attachDocument(requirementCode: string, mediaId: string) {
  return unwrap(await api().PUT("/api/v1/tutors/me/verification/documents/{requirementCode}", { params: { path: { requirementCode } }, body: { mediaId } }));
}

export async function detachDocument(requirementCode: string) {
  return unwrap(await api().DELETE("/api/v1/tutors/me/verification/documents/{requirementCode}", { params: { path: { requirementCode } } }));
}

export const submitVerification = async () => unwrap(await api().POST("/api/v1/tutors/me/verification/submit"));
export const submitListing = async () => unwrap(await api().POST("/api/v1/tutors/me/listing/submit"));

// --- the tutor's directory profile (M26) ---------------------------------------------------------------------------

export async function updateDirectorySettings(body: TutorDirectorySettingsUpdate) {
  return unwrap(await api().PATCH("/api/v1/tutors/me/directory", { body }));
}

export async function replaceLocations(locations: TutorLocationEntry[]) {
  return unwrap(await api().PUT("/api/v1/tutors/me/locations", { body: { locations } }));
}

export async function replaceAvailability(slots: TutorAvailabilitySlot[]) {
  return unwrap(await api().PUT("/api/v1/tutors/me/availability", { body: { slots } }));
}

export async function updateSubjectDetails(subjectId: string, body: TutorSubjectDetails) {
  return unwrap(await api().PATCH("/api/v1/tutors/me/subjects/{subjectId}", { params: { path: { subjectId } }, body }));
}

export const fetchPreview = async () => unwrap(await api().GET("/api/v1/tutors/me/directory-preview"));

// --- the reviewer's side -------------------------------------------------------------------------------------------

export async function fetchQueue(status: QueueStatus, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutors/verification-requests", { params: { query: { status, cursor, limit: REVIEW_PAGE } } }));
}

/** One request with its documents and qualifications. Every read is audited and rate limited: ask once, when it is opened. */
export async function fetchRequest(requestId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutors/verification-requests/{requestId}", { params: { path: { requestId } } }));
}

export async function decideRequest(requestId: string, body: TutorRequestDecision) {
  return unwrap(await api().POST("/api/v1/platform/tutors/verification-requests/{requestId}/decision", { params: { path: { requestId } }, body }));
}

export async function decideDocument(requestId: string, requirementCode: string, body: TutorItemDecision) {
  return unwrap(
    await api().PUT("/api/v1/platform/tutors/verification-requests/{requestId}/documents/{requirementCode}", {
      params: { path: { requestId, requirementCode } },
      body,
    }),
  );
}

export async function decideQualification(requestId: string, qualificationId: string, body: TutorItemDecision) {
  return unwrap(
    await api().PUT("/api/v1/platform/tutors/verification-requests/{requestId}/qualifications/{qualificationId}", {
      params: { path: { requestId, qualificationId } },
      body,
    }),
  );
}

export async function fetchListingReviews(cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutors/listing-reviews", { params: { query: { cursor, limit: REVIEW_PAGE } } }));
}

export async function decideListing(tutorId: string, body: TutorListingDecision) {
  ensureOk(await api().POST("/api/v1/platform/tutors/{tutorId}/listing/decision", { params: { path: { tutorId } }, body }));
}

export async function fetchClassReviews(cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-class-reviews", { params: { query: { cursor, limit: REVIEW_PAGE } } }));
}

export async function decideClassReview(classId: string, body: ClassReviewDecision) {
  ensureOk(await api().POST("/api/v1/platform/tutoring/group-classes/{classId}/review", { params: { path: { classId } }, body }));
}

export async function suspendTutor(tutorId: string, reasonCode: ReasonCode) {
  ensureOk(await api().POST("/api/v1/platform/tutors/{tutorId}/suspend", { params: { path: { tutorId } }, body: { reasonCode } }));
}

export async function reinstateTutor(tutorId: string) {
  ensureOk(await api().POST("/api/v1/platform/tutors/{tutorId}/reinstate", { params: { path: { tutorId } } }));
}

// --- identity documents ----------------------------------------------------------------------------------------------

/**
 * The one-time link to an identity or qualification document, asked for on a button press and opened at once in a new
 * tab. An image is shown through its re-encoded MEDIUM rendition (the API never signs an image original), a PDF through
 * its original. The link is never kept: not in the query cache, not in storage, and the HTTP cache is bypassed.
 * Every read is audited by the API.
 */
export async function openDocument(mediaId: string, kind: "pdf" | "image"): Promise<void> {
  const variant = kind === "pdf" ? "ORIGINAL" : "MEDIUM";
  const signed = unwrap(
    await api().GET("/api/v1/media/{id}/url", {
      params: { path: { id: mediaId }, query: { variant } },
      cache: "no-store",
    }),
  );
  window.open(signed.url, "_blank", "noopener,noreferrer");
}
