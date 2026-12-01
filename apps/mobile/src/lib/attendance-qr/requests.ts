import type { components } from '@school/api-client';

import { api } from '@/lib/api';
import { ApiRequestError, parseRetryAfter, request, unwrap } from '@/lib/api-error';

import { classifyAnswer, type OnlineAnswer } from './online';

/**
 * The QR check-in calls, one per endpoint, typed from the generated client. Only the two session creates carry an
 * `Idempotency-Key` (a retry of the same "show the code" tap finds the session the first call opened). **Nothing here sends or
 * reads a location** (D38). The codes answer is returned to the display and never cached by a query: the caller keeps it in memory.
 */

export const fetchMethods = (schoolId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/attendance/methods', { params: { path: { schoolId } } })));

export const openClassSession = (
  schoolId: string,
  classId: string,
  body: components['schemas']['OpenClassQrSessionRequest'],
  idempotencyKey: string,
) =>
  request(async () =>
    unwrap(
      await api.POST('/api/v1/schools/{schoolId}/classes/{classId}/attendance/qr-sessions', {
        params: { path: { schoolId, classId } },
        body,
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
    ),
  );

export const openStaffSession = (
  schoolId: string,
  body: components['schemas']['OpenStaffQrSessionRequest'],
  idempotencyKey: string,
) =>
  request(async () =>
    unwrap(
      await api.POST('/api/v1/schools/{schoolId}/staff-attendance/qr-sessions', {
        params: { path: { schoolId } },
        body,
        headers: { 'Idempotency-Key': idempotencyKey },
      }),
    ),
  );

export const fetchSession = (schoolId: string, sessionId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}', { params: { path: { schoolId, sessionId } } })));

/** The current window and about ten minutes of windows ahead. Secrets: the caller must not cache or log the answer. */
export const fetchCodes = (schoolId: string, sessionId: string) =>
  request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/codes', { params: { path: { schoolId, sessionId } } })));

export const closeSession = (schoolId: string, sessionId: string) =>
  request(async () => unwrap(await api.POST('/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/close', { params: { path: { schoolId, sessionId } } })));

export const removeEntry = (schoolId: string, sessionId: string, checkinId: string) =>
  request(async () =>
    unwrap(await api.DELETE('/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/check-ins/{checkinId}', { params: { path: { schoolId, sessionId, checkinId } } })),
  );

/** Reads the answer of a check-in, whatever its status (a refusal is a 409 with a body, not an error). */
async function answerOf(call: Promise<{ data?: unknown; error?: unknown; response: Response }>): Promise<OnlineAnswer> {
  try {
    const { data, error, response } = await call;
    return classifyAnswer(response.status, data ?? error, parseRetryAfter(response.headers?.get('Retry-After')));
  } catch (cause) {
    throw new ApiRequestError(undefined, undefined, { cause });
  }
}

/**
 * The person's own check-in with the part after the dot of a class code or a staff code. The caller is the signed-in
 * student (class code) or staff member (staff code); the API checks it. A transport failure throws an `ApiRequestError`
 * without a status (offline: students have no queue, they scan again).
 */
export const checkInOwn = (schoolId: string, sessionId: string, code: string): Promise<OnlineAnswer> =>
  answerOf(api.POST('/api/v1/schools/{schoolId}/attendance/qr-sessions/{sessionId}/check-ins', { params: { path: { schoolId, sessionId } }, body: { code } }));

/** A manager scans a staff member's card (online only). `clientOpId` makes a retry answer the first outcome. */
export const scanStaffCard = (schoolId: string, token: string, clientOpId: string): Promise<OnlineAnswer> =>
  answerOf(api.POST('/api/v1/schools/{schoolId}/staff-attendance/scans', { params: { path: { schoolId } }, body: { token, clientOpId } }));
