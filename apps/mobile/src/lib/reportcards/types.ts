import type { components } from '@school/api-client';

type S = components['schemas'];

/** An issued report card or transcript of the student, as the API lists it (the PDF opens through `mediaId`). */
export type MyDocument = S['MySchoolDocument'];
export type DocumentType = MyDocument['documentType'];
export type TranscriptPurpose = NonNullable<MyDocument['purpose']>;

export type TranscriptRequest = S['TranscriptRequestItem'];
export type RequestStatus = TranscriptRequest['status'];
export type DeclineReason = NonNullable<TranscriptRequest['declineReason']>;
