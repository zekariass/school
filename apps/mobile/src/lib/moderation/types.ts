import type { components } from '@school/api-client';

type S = components['schemas'];

/** What the API accepts (`POST /moderation/reports`). */
export type ReportRequest = S['ModerationReportRequest'];
export type ReportReasonCode = ReportRequest['reasonCode'];
export type ApiTargetType = ReportRequest['targetType'];
export type ReportReceipt = S['ModerationReportReceipt'];
export type EmergencyInfo = S['SafetyEmergencyInfo'];

/**
 * The target types the phone offers a Report action for: those that have a `ReportTarget` on the API (U-27 added the portfolio item
 * and the announcement). A type without an owner would be answered 400 `moderation.target_type_unsupported`.
 */
export type ReportableType = Extract<ApiTargetType, 'POST' | 'POST_COMMENT' | 'STORY' | 'MESSAGE' | 'USER' | 'PORTFOLIO_ITEM' | 'ANNOUNCEMENT' | 'LIBRARY_RESOURCE' | 'TUTOR_PROFILE' | 'TUTORING_LESSON' | 'TUTORING_GROUP_SESSION' | 'TUTOR_REVIEW'>;

/**
 * What is being reported: ids only (never the content, never a name). `schoolId` is used to pick the country of the safety text;
 * a message in a conversation may not carry one.
 */
export interface ReportTarget {
  type: ReportableType;
  id: string;
  schoolId?: string | null | undefined;
}
