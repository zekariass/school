import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { InboxRole, SendRequest, StartRequest } from "./types";

const api = () => getBrowserApi();

export const INBOX_PAGE = 20;
export const MESSAGE_PAGE = 30;

export const fetchInquiryCapabilities = async () => unwrap(await api().GET("/api/v1/tutor-inquiries/capabilities"));

export const fetchInbox = async (role: InboxRole, cursor: string | undefined) =>
  unwrap(await api().GET("/api/v1/tutor-inquiries", { params: { query: { role, cursor, limit: INBOX_PAGE } } }));

export const fetchInquiry = async (inquiryId: string) =>
  unwrap(await api().GET("/api/v1/tutor-inquiries/{inquiryId}", { params: { path: { inquiryId } } }));

export const fetchInquiryMessages = async (inquiryId: string, cursor: string | undefined) =>
  unwrap(await api().GET("/api/v1/tutor-inquiries/{inquiryId}/messages", { params: { path: { inquiryId }, query: { cursor, limit: MESSAGE_PAGE } } }));

/**
 * The first message. `clientRequestId` makes a retry answer with the same inquiry; the `Idempotency-Key` repeats it, so a
 * request that did arrive is never stored twice.
 */
export const startInquiry = async (body: StartRequest) =>
  unwrap(await api().POST("/api/v1/tutor-inquiries", { headers: { "Idempotency-Key": body.clientRequestId }, body }));

/** A later message: no `Idempotency-Key`, the `clientMessageId` of the body does that. */
export const sendInquiryMessage = async (inquiryId: string, body: SendRequest) =>
  unwrap(await api().POST("/api/v1/tutor-inquiries/{inquiryId}/messages", { params: { path: { inquiryId } }, body }));

export const markInquiryRead = async (inquiryId: string) =>
  ensureOk(await api().POST("/api/v1/tutor-inquiries/{inquiryId}/read", { params: { path: { inquiryId } } }));

export const closeInquiry = async (inquiryId: string) =>
  unwrap(await api().POST("/api/v1/tutor-inquiries/{inquiryId}/close", { params: { path: { inquiryId } } }));

export const blockInquiryPerson = async (inquiryId: string) =>
  unwrap(await api().POST("/api/v1/tutor-inquiries/{inquiryId}/block", { params: { path: { inquiryId } } }));

export const fetchInquiryBlocks = async () => unwrap(await api().GET("/api/v1/tutor-inquiries/blocks"));

export const liftInquiryBlock = async (blockId: string) =>
  ensureOk(await api().DELETE("/api/v1/tutor-inquiries/blocks/{blockId}", { params: { path: { blockId } } }));

// ---- the tutor terms -----------------------------------------------------------------------------------------------

export const fetchTutorTerms = async () => unwrap(await api().GET("/api/v1/tutors/me/terms"));

export const acceptTutorTerms = async (versionId: string) => unwrap(await api().POST("/api/v1/tutors/me/terms/accept", { body: { versionId } }));

// ---- the platform moderator's case-bound read ----------------------------------------------------------------------

/** The audited, reason-bound, rate-limited read of a tutor conversation: only on a person's request, never cached. */
export const caseReadTutorInquiry = async (conversationId: string, body: { caseId: string; reason: string; cursor?: string; limit?: number }) =>
  unwrap(await api().POST("/api/v1/platform/tutor-inquiries/conversations/{conversationId}/case-read", { params: { path: { conversationId } }, body }));
