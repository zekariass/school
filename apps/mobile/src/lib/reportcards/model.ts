import type { DeclineReason, DocumentType, MyDocument, RequestStatus, TranscriptPurpose, TranscriptRequest } from './types';

/**
 * Layout helpers for what a family reads. Nothing here filters, sorts, sums or ranks: documents and requests are shown in the
 * order and with the values the API sent, and a mark, an average or a rank never appears (it is inside the PDF the school
 * issued, and only there).
 */

/** Catalog keys by enum value, written out so the type checker verifies them and a test checks that each exists in en and am. */
export const DOCUMENT_TYPE_LABEL = {
  REPORT_CARD: 'mobile.reportcards.type.REPORT_CARD',
  TRANSCRIPT: 'mobile.reportcards.type.TRANSCRIPT',
} as const satisfies Record<DocumentType, string>;

export const PURPOSE_LABEL = {
  TRANSFER: 'mobile.reportcards.purpose.TRANSFER',
  STUDENT_COPY: 'mobile.reportcards.purpose.STUDENT_COPY',
  SCHOLARSHIP: 'mobile.reportcards.purpose.SCHOLARSHIP',
  OTHER: 'mobile.reportcards.purpose.OTHER',
} as const satisfies Record<TranscriptPurpose, string>;

export const REQUEST_STATUS_LABEL = {
  OPEN: 'mobile.reportcards.requests.status.OPEN',
  FULFILLED: 'mobile.reportcards.requests.status.FULFILLED',
  DECLINED: 'mobile.reportcards.requests.status.DECLINED',
} as const satisfies Record<RequestStatus, string>;

export const DECLINE_LABEL = {
  NO_PUBLISHED_RESULTS: 'mobile.reportcards.requests.decline.NO_PUBLISHED_RESULTS',
  DUPLICATE: 'mobile.reportcards.requests.decline.DUPLICATE',
  CONTACT_SCHOOL: 'mobile.reportcards.requests.decline.CONTACT_SCHOOL',
  OTHER: 'mobile.reportcards.requests.decline.OTHER',
} as const satisfies Record<DeclineReason, string>;

/** The purposes a family may ask for, in the API's order. */
export const PURPOSES: readonly TranscriptPurpose[] = ['TRANSFER', 'STUDENT_COPY', 'SCHOLARSHIP', 'OTHER'];

/** The parts of a document's heading: its period and class (a report card), each only when the API sent it. */
export function documentHeading(document: Pick<MyDocument, 'periodName' | 'className'>): string[] {
  return [document.periodName, document.className].filter((part): part is string => typeof part === 'string' && part.length > 0);
}

/**
 * Whether the API listed a request of this student that is still open. The API allows one open request per student (409
 * `reportcards.request_exists`), so the button waits instead of failing; the API still decides.
 */
export function hasOpenRequest(requests: readonly Pick<TranscriptRequest, 'status'>[] | undefined): boolean {
  return (requests ?? []).some((request) => request.status === 'OPEN');
}

export interface DocumentsChild {
  studentId: string;
  schools: readonly { schoolId: string }[];
}

/**
 * The child a guardian's page opens on: the one asked for, else (a notification names only the school) the first child of that
 * school, else the first. The caller passes only children whose link allows academics; the API decides again.
 */
export function chooseChild<T extends DocumentsChild>(children: readonly T[], studentId: string | null | undefined, schoolId: string | null | undefined): T | null {
  if (studentId) return children.find((child) => child.studentId === studentId) ?? null;
  return children.find((child) => child.schools.some((school) => school.schoolId === schoolId)) ?? children[0] ?? null;
}
