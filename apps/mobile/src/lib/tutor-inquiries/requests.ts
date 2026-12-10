import { api } from '@/lib/api';
import { assertOk, request, unwrap } from '@/lib/api-error';
import { classifyFailure, type OutboxEntry, type SendOutcome } from '@/lib/messaging/outbox';

import { INQUIRY_PAGE_SIZE } from './keys';
import { MESSAGE_PAGE_SIZE } from './types';
import type { BlockView, InquiryCapabilities, InquiryMessagePage, InquiryPage, InquiryView, SendResult, StartRequest } from './types';

/**
 * One call per endpoint, typed from the generated client. Words go through these functions in memory only; nothing is logged or
 * stored. Starting an inquiry is the one `@Idempotent` create (an `Idempotency-Key` plus the `clientRequestId`); a later message is
 * made idempotent by its `clientMessageId`; close, block and read carry no key.
 */

const inquiryPath = (inquiryId: string) => ({ params: { path: { inquiryId } } });

export const fetchCapabilities = (): Promise<InquiryCapabilities> => request(async () => unwrap(await api.GET('/api/v1/tutor-inquiries/capabilities')));

/** Both sides at once: the API answers each inquiry with the caller's own role (`myRole`), so one list serves a parent and a tutor. */
export const fetchInquiries = (cursor?: string): Promise<InquiryPage> =>
  request(async () => unwrap(await api.GET('/api/v1/tutor-inquiries', { params: { query: { limit: INQUIRY_PAGE_SIZE, ...(cursor ? { cursor } : {}) } } })));

export const fetchInquiry = (inquiryId: string): Promise<InquiryView> =>
  request(async () => unwrap(await api.GET('/api/v1/tutor-inquiries/{inquiryId}', inquiryPath(inquiryId))));

export const fetchMessages = (inquiryId: string, cursor?: string): Promise<InquiryMessagePage> =>
  request(async () =>
    unwrap(
      await api.GET('/api/v1/tutor-inquiries/{inquiryId}/messages', {
        params: { path: { inquiryId }, query: { limit: MESSAGE_PAGE_SIZE, ...(cursor ? { cursor } : {}) } },
      }),
    ),
  );

export const fetchBlocks = (): Promise<BlockView[]> => request(async () => unwrap(await api.GET('/api/v1/tutor-inquiries/blocks')));

// --- starting ----------------------------------------------------------------------------------------------------------

/** The first message: 201 for a new inquiry, 200 for the same one again (a retry with the same `clientRequestId`). */
export const startInquiry = (body: StartRequest, { idempotencyKey }: { idempotencyKey: string }): Promise<InquiryView> =>
  request(async () => unwrap(await api.POST('/api/v1/tutor-inquiries', { body, headers: { 'Idempotency-Key': idempotencyKey } })));

// --- sending -----------------------------------------------------------------------------------------------------------

/**
 * Sends a message and answers the way the outbox reads it: accepted (201, or 200 for a message that was stored already: the same
 * `clientMessageId` never makes a second message), retryable (no answer, 401, 408, 425, 429, 5xx) or final (the other 4xx, with the
 * API's localized problem). A transport failure never throws.
 */
export async function sendMessage(inquiryId: string, input: { clientMessageId: string; body: string }): Promise<SendOutcome<SendResult>> {
  try {
    const result = await api.POST('/api/v1/tutor-inquiries/{inquiryId}/messages', {
      params: { path: { inquiryId } },
      body: { clientMessageId: input.clientMessageId, body: input.body },
    });
    if (result.data !== undefined && result.response.ok) return { kind: 'sent', result: result.data };
    const problem = (result.error ?? undefined) as { code?: string; title?: string; detail?: string } | undefined;
    const retryAfter = Number(result.response.headers?.get('Retry-After'));
    return classifyFailure({
      status: result.response.status,
      retryAfterSeconds: Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter : undefined,
      problem: problem && typeof problem === 'object' ? { code: problem.code, title: problem.title, detail: problem.detail } : undefined,
    });
  } catch {
    return classifyFailure({});
  }
}

/** The outbox's transport: the same call for every attempt of an entry, with the entry's own `clientMessageId`. */
export const outboxTransport = (entry: OutboxEntry): Promise<SendOutcome<SendResult>> =>
  sendMessage(entry.conversationId, { clientMessageId: entry.clientMessageId, body: entry.body });

// --- the inquiry itself ------------------------------------------------------------------------------------------------

/** Marks every message read for the caller (idempotent, never moves back). */
export const markRead = (inquiryId: string): Promise<void> =>
  request(async () => assertOk(await api.POST('/api/v1/tutor-inquiries/{inquiryId}/read', inquiryPath(inquiryId))));

/** Either side closes the inquiry: read-only for both from then on. */
export const closeInquiry = (inquiryId: string): Promise<InquiryView> =>
  request(async () => unwrap(await api.POST('/api/v1/tutor-inquiries/{inquiryId}/close', inquiryPath(inquiryId))));

/** Blocks the other side: the inquiry closes and no new one can start between the two. */
export const blockPerson = (inquiryId: string): Promise<BlockView> =>
  request(async () => unwrap(await api.POST('/api/v1/tutor-inquiries/{inquiryId}/block', inquiryPath(inquiryId))));

export const unblockPerson = (blockId: string): Promise<void> =>
  request(async () => assertOk(await api.DELETE('/api/v1/tutor-inquiries/blocks/{blockId}', { params: { path: { blockId } } })));
