import type { components } from "@school/api-client";

type S = components["schemas"];

export type InquiryCapabilities = S["TutorInquiryCapabilities"];
export type InquiryNotice = S["TutorInquiryNotice"];
export type InquirySummary = S["TutorInquirySummary"];
export type InquiryView = S["TutorInquiryView"];
export type InquiryMessage = S["TutorInquiryMessage"];
export type InquiryMessagePage = S["TutorInquiryMessagePage"];
export type InquiryBlock = S["TutorInquiryBlock"];
export type StartRequest = S["TutorInquiryStartRequest"];
export type SendRequest = S["TutorInquirySendRequest"];
export type CaseRead = S["TutorInquiryCaseRead"];
export type CaseReadMessage = S["TutorInquiryCaseReadMessage"];
export type TutorTerms = S["TutorTermsView"];

export type AgeBand = StartRequest["ageBand"];
export type InquirerRole = StartRequest["inquirerRole"];

/** Display order of the age bands the API lists. */
export const AGE_BANDS: readonly AgeBand[] = ["PRIMARY", "LOWER_SECONDARY", "UPPER_SECONDARY", "ADULT"];
export const INQUIRER_ROLES: readonly InquirerRole[] = ["PARENT", "LEARNER"];
/** The two sides of the inbox (`role` of `GET /tutor-inquiries`). */
export type InboxRole = "INQUIRER" | "TUTOR";
