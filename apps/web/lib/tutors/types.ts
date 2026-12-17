import type { components } from "@school/api-client";

type S = components["schemas"];

export type TutorCapabilities = S["TutorCapabilities"];
export type TutorProfile = S["TutorProfileView"];
export type TutorQualification = S["TutorQualificationView"];
export type TutorLanguage = S["TutorLanguageEntry"];
export type TutorVerification = S["TutorVerificationView"];
export type TutorRequirement = S["TutorRequirementView"];
export type TutorQualificationRequest = S["TutorQualificationRequest"];
export type TutorQualificationUpdate = S["TutorQualificationUpdateRequest"];
export type TutorProfileUpdate = S["UpdateTutorProfileRequest"];
export type TutorProfileCreate = S["CreateTutorProfileRequest"];
export type TutorSubject = S["TutorSubjectView"];
export type TutorDirectorySettingsUpdate = S["TutorDirectorySettingsRequest"];
export type TutorLocationEntry = S["TutorLocationRequest"];
export type TutorAvailabilitySlot = S["TutorAvailabilitySlotRequest"];
export type TutorSubjectDetails = S["TutorSubjectDetailsRequest"];

export type TutorReviewDetail = S["TutorReviewDetail"];
export type TutorReviewDocument = S["TutorReviewDocumentView"];
export type TutorReviewQualification = S["TutorReviewQualificationView"];
export type TutorQueueItem = S["TutorReviewQueueItem"];
export type TutorListingReviewItem = S["TutorListingReviewItem"];
export type TutorRequestDecision = S["TutorRequestDecisionRequest"];
export type TutorItemDecision = S["TutorItemDecisionRequest"];
export type TutorListingDecision = S["TutorListingDecisionRequest"];
/** D67: a group class is reviewed on its own (`GET /platform/tutoring/group-class-reviews`). */
export type ClassReviewItem = S["TutoringGroupClassReviewItem"];
export type ClassReviewDecision = S["TutoringGroupClassReviewRequest"];
export type ClassReviewReason = NonNullable<ClassReviewDecision["reasonCode"]>;

export type VerificationStatus = NonNullable<TutorProfile["verificationStatus"]>;
export type ListingStatus = NonNullable<TutorProfile["listingStatus"]>;
export type RequestStatus = NonNullable<TutorVerification["requestStatus"]>;
export type QualificationType = TutorQualificationRequest["type"];
export type Proficiency = TutorLanguage["proficiency"];
export type ReasonCode = NonNullable<TutorListingDecision["reasonCode"]>;
export type RequestDecisionCode = TutorRequestDecision["decision"];

/** The reason codes the API knows (a code, never text: what a tutor sees, and what a reviewer picks). */
export const REASON_CODES: readonly ReasonCode[] = ["INCOMPLETE", "UNREADABLE", "MISMATCH", "EXPIRED", "NOT_ACCEPTED", "NOT_ELIGIBLE", "OTHER"];
/** The reasons a reviewer may give when a class goes back to its draft (a code, never text). */
export const CLASS_REVIEW_REASONS: readonly ClassReviewReason[] = ["INCOMPLETE", "UNREADABLE", "NOT_ACCEPTED", "IMAGE_NOT_ACCEPTED", "OTHER"];
export const QUALIFICATION_TYPES: readonly QualificationType[] = ["DEGREE", "DIPLOMA", "CERTIFICATE", "TEACHING_LICENSE", "EXPERIENCE"];
export const VERIFICATION_STATUSES: readonly VerificationStatus[] = ["UNVERIFIED", "PENDING_REVIEW", "VERIFIED", "REJECTED", "SUSPENDED"];
export const PROFICIENCIES: readonly Proficiency[] = ["NATIVE", "FLUENT", "CONVERSATIONAL"];
/** The request statuses a reviewer can list (a draft is the tutor's own and never reaches the queue). */
export const QUEUE_STATUSES = ["PENDING_REVIEW", "NEEDS_INFO", "VERIFIED", "REJECTED"] as const;
export type QueueStatus = (typeof QUEUE_STATUSES)[number];

/** Limits of the API, mirrored for the forms (the API checks again). */
export const LIMITS = {
  headline: 120,
  bio: 2000,
  yearsExperience: 70,
  subjects: 20,
  subjectName: 80,
  languages: 10,
  qualifications: 20,
  qualificationText: 160,
  yearMin: 1900,
  yearMax: 2100,
  note: 500,
} as const;
