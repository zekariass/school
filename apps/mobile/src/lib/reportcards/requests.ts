import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';

import type { MyDocument, TranscriptPurpose, TranscriptRequest } from './types';

/**
 * One call per endpoint of report cards that a family uses, typed from the generated client. A student reads their own (no
 * `studentId`), a guardian names the child; the API authorizes every read.
 */

const child = (studentId: string | undefined) => (studentId ? { studentId } : {});

/** The issued documents of the student, in the API's order. Not paged: the API sends at most 200 small rows. */
export const fetchDocuments = (schoolId: string, studentId: string | undefined): Promise<MyDocument[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/my-documents', { params: { path: { schoolId }, query: child(studentId) } })));

/** The student's transcript requests, newest first (the API's order, at most 50). */
export const fetchRequests = (schoolId: string, studentId: string | undefined): Promise<TranscriptRequest[]> =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/my-transcript-requests', { params: { path: { schoolId }, query: child(studentId) } })));

/** Asks the school for a transcript. The key is made once per user action by the sheet, so a retry files one request. */
export const requestTranscript = (
  schoolId: string,
  body: { purpose: TranscriptPurpose; studentId?: string | undefined },
  { idempotencyKey }: { idempotencyKey: string },
): Promise<TranscriptRequest> =>
  request(async () =>
    unwrap(
      await api.POST('/api/v1/schools/{schoolId}/transcript-requests', {
        params: { path: { schoolId } },
        body: { purpose: body.purpose, ...(body.studentId ? { studentId: body.studentId } : {}) },
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
    ),
  );

/**
 * A signed link (five minutes) to the PDF of a document the API listed. The API records every read, so this is asked only when
 * the person taps the button, never ahead of time, and the link is used once by the caller and kept nowhere.
 */
export const fetchPdfLink = (mediaId: string): Promise<string> =>
  request(async () => unwrap(await api.GET('/api/v1/media/{id}/url', { params: { path: { id: mediaId }, query: { variant: 'ORIGINAL' } } })).url);
