/** Data governance (M21a): the API's types and the closed lists the screens offer. Codes only, never text of a person. */
import type { components } from "@school/api-client";

type S = components["schemas"];

export type DataRequest = S["DataRequest"];
export type DataExport = S["DataExport"];
export type PlatformDataRequest = S["PlatformDataRequest"];
export type SchoolDataRequest = S["SchoolDataRequest"];
export type DataRequestApproval = S["DataRequestApproval"];
export type DataRequestOutcome = S["DataRequestOutcome"];
export type LegalHold = S["LegalHold"];
export type RetentionPolicy = S["RetentionPolicy"];
export type RetentionPolicyList = S["RetentionPolicyList"];
export type RetentionCategory = S["RetentionCategory"];
export type SchoolRetentionPolicies = S["SchoolRetentionPolicies"];
export type SchoolRetentionPolicy = S["SchoolRetentionPolicy"];

export type RequestType = DataRequest["type"];
export type PublicStatus = DataRequest["status"];
export type StoredStatus = PlatformDataRequest["status"];
export type ReasonCode = NonNullable<S["DataRequestDecisionRequest"]["reasonCode"]>;
export type HoldReason = NonNullable<S["PlaceRequest"]["reasonCode"]>;
export type HoldTargetType = NonNullable<S["PlaceRequest"]["targetType"]>;
export type PolicyAction = NonNullable<S["PolicyRequest"]["action"]>;
export type PolicyScope = NonNullable<S["PolicyRequest"]["scopeType"]>;
export type RetainedReason = DataRequestOutcome["retainedReasons"][number];
export type Outcome = DataRequestOutcome["outcome"];

/** Reason codes of a refusal (the API's closed list; a refusal's reason is never free text). */
export const REASON_CODES: readonly ReasonCode[] = ["SCHOOL_RECORD_REQUIRED", "LEGAL_OBLIGATION", "IDENTITY_NOT_CONFIRMED", "OTHER"];
export const HOLD_REASONS: readonly HoldReason[] = ["LITIGATION", "INVESTIGATION", "REGULATOR_REQUEST", "SAFEGUARDING", "OTHER"];
export const PUBLIC_STATUSES: readonly PublicStatus[] = ["IN_REVIEW", "IN_PROGRESS", "READY", "COMPLETED", "REFUSED", "CANCELLED", "EXPIRED"];
export const STORED_STATUSES: readonly StoredStatus[] = [
  "AWAITING_APPROVAL",
  "HELD",
  "APPROVED",
  "READY",
  "COMPLETED",
  "PARTIALLY_COMPLETED",
  "REFUSED",
  "CANCELLED",
  "EXPIRED",
];
export const POLICY_ACTIONS: readonly PolicyAction[] = ["DELETE", "ANONYMIZE"];
export const OUTCOMES: readonly Outcome[] = ["ERASED", "PARTLY_RETAINED", "RETAINED", "NOTHING_HELD", "NOT_SUPPORTED", "FAILED"];
export const RETAINED_REASONS: readonly RetainedReason[] = ["LEGAL_HOLD", "MODERATION_EVIDENCE", "SAFEGUARDING_RECORD", "LEGAL_RECORD", "ACTIVE_ROLE"];

/** The limits the API enforces (its messages are the authority; these only stop an obviously wrong entry early). */
export const LIMITS = {
  /** A hold's note: plain text, at most this many characters (`governance.note_too_long`). */
  note: 500,
  retentionDaysMin: 1,
  retentionDaysMax: 36_500,
} as const;
