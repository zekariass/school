import type { ReportReasonCode, ReportableType } from './types';

/**
 * The reasons the report sheet offers, in this order. The codes are the API's own (`ModerationReportRequest.reasonCode`; there is
 * no endpoint that lists them, so the generated type is the contract and `reasons.test.ts` compares this list with `openapi.json`).
 * COPYRIGHT and INACCURATE are offered for a library resource only (`reasonsFor`).
 * The API decides what each reason leads to (SAFETY_CONCERN and HARASSMENT start a case at HIGH priority): this list only names them.
 */
export const REPORT_REASONS = ['HARASSMENT', 'INAPPROPRIATE', 'SAFETY_CONCERN', 'PRIVACY', 'SPAM', 'OTHER'] as const satisfies readonly ReportReasonCode[];

export const LIBRARY_REASONS = ['COPYRIGHT', 'INACCURATE', ...REPORT_REASONS] as const satisfies readonly ReportReasonCode[];

export type OfferedReason = (typeof LIBRARY_REASONS)[number];

export function reasonsFor(type?: ReportableType): readonly OfferedReason[] {
  return type === 'LIBRARY_RESOURCE' ? LIBRARY_REASONS : REPORT_REASONS;
}

/** Catalog keys by reason code (plural-free texts). */
export const REASON_LABEL = {
  HARASSMENT: 'mobile.moderation.reason.harassment',
  INAPPROPRIATE: 'mobile.moderation.reason.inappropriate',
  SAFETY_CONCERN: 'mobile.moderation.reason.safetyConcern',
  PRIVACY: 'mobile.moderation.reason.privacy',
  SPAM: 'mobile.moderation.reason.spam',
  OTHER: 'mobile.moderation.reason.other',
  COPYRIGHT: 'mobile.moderation.reason.copyright',
  INACCURATE: 'mobile.moderation.reason.inaccurate',
} as const satisfies Record<OfferedReason, string>;

/** The intro line of the sheet by what is reported. */
export const INTRO_LABEL = {
  POST: 'mobile.moderation.intro.post',
  POST_COMMENT: 'mobile.moderation.intro.comment',
  STORY: 'mobile.moderation.intro.story',
  MESSAGE: 'mobile.moderation.intro.message',
  USER: 'mobile.moderation.intro.person',
  PORTFOLIO_ITEM: 'mobile.moderation.intro.portfolioItem',
  ANNOUNCEMENT: 'mobile.moderation.intro.announcement',
  LIBRARY_RESOURCE: 'mobile.moderation.intro.libraryResource',
  TUTOR_PROFILE: 'mobile.moderation.intro.tutorProfile',
  TUTORING_LESSON: 'mobile.moderation.intro.tutoringLesson',
  TUTORING_GROUP_SESSION: 'mobile.moderation.intro.tutoringGroupSession',
  TUTOR_REVIEW: 'mobile.moderation.intro.tutorReview',
} as const;

export function isOfferedReason(value: unknown, type?: ReportableType): value is OfferedReason {
  return typeof value === 'string' && (reasonsFor(type) as readonly string[]).includes(value);
}
