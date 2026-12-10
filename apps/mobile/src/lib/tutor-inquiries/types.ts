import type { components } from '@school/api-client';

type S = components['schemas'];

export type InquiryCapabilities = S['TutorInquiryCapabilities'];
export type InquiryNotice = S['TutorInquiryNotice'];
export type InquirySummary = S['TutorInquirySummary'];
export type InquiryView = S['TutorInquiryView'];
export type InquiryMessage = S['TutorInquiryMessage'];
export type InquiryMessagePage = S['TutorInquiryMessagePage'];
export type SendResult = S['TutorInquirySendResult'];
export type StartRequest = S['TutorInquiryStartRequest'];
export type BlockView = S['TutorInquiryBlock'];
export type InquiryPage = { items: InquirySummary[]; nextCursor?: string | undefined };

export type AgeBand = InquirySummary['ageBand'];
export type InquirerRole = InquirySummary['inquirerRole'];

/** Messages of an inquiry a page loads (older ones load as the person scrolls up). */
export const MESSAGE_PAGE_SIZE = 30;
/** The longest later message (the API's own text: "1 to 2,000 characters"; it is not in the capabilities, and the API refuses a longer one). */
export const REPLY_MAX_CHARS = 2000;
