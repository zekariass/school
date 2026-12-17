import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type SchoolDocument = S["SchoolDocument"];
export type MyDocument = S["MySchoolDocument"];
export type TranscriptRequest = S["TranscriptRequestItem"];
export type DocumentCapabilities = S["ReportCardCapabilities"];
export type DocumentTemplate = S["SchoolDocumentTemplate"];
export type ClassIssueRequest = S["ReportCardIssueRequest"];
export type ClassIssueResult = S["ReportCardIssueResult"];
export type IssueOutcome = S["ReportCardIssueItem"]["outcome"];
export type TranscriptBody = S["TranscriptPrepareRequest"];
export type DocumentType = SchoolDocument["documentType"];
export type DocumentStatus = SchoolDocument["status"];
export type TranscriptPurpose = TranscriptBody["purpose"];
export type RevocationReason = S["SchoolDocumentRevokeRequest"]["reasonCode"];
export type DeclineReason = S["TranscriptRequestDecline"]["reasonCode"];
export type RequestStatus = TranscriptRequest["status"];

export const DOCUMENT_TYPES: readonly DocumentType[] = ["REPORT_CARD", "TRANSCRIPT"];
export const DOCUMENT_STATUSES: readonly DocumentStatus[] = ["PENDING_SIGNATURE", "ISSUED", "SUPERSEDED", "REVOKED", "CANCELLED"];
export const PURPOSES: readonly TranscriptPurpose[] = ["TRANSFER", "STUDENT_COPY", "SCHOLARSHIP", "OTHER"];
export const REVOCATION_REASONS: readonly RevocationReason[] = ["CORRECTION", "ISSUED_IN_ERROR", "FRAUD", "OTHER"];
export const DECLINE_REASONS: readonly DeclineReason[] = ["NO_PUBLISHED_RESULTS", "DUPLICATE", "CONTACT_SCHOOL", "OTHER"];
export const REQUEST_STATUSES: readonly RequestStatus[] = ["OPEN", "FULFILLED", "DECLINED"];

/** Page size of the registry and of the request queue ("Load more"). */
export const DOCUMENTS_PAGE = 25;
/** Documents name children: they stay in memory for three minutes after their screen is left, and are never persisted. */
export const DOCUMENTS_GC_MS = 3 * 60_000;

const api = () => getBrowserApi();

export interface RegistryFilters {
  type?: DocumentType;
  status?: DocumentStatus;
  studentId?: string;
  classId?: string;
  academicPeriodId?: string;
}

/** Query keys. Everything under one root (`reportcards`), in memory only; ids and enum codes only. */
export const rk = {
  school: (schoolId: string) => ["reportcards", schoolId] as const,
  capabilities: (schoolId: string) => ["reportcards", schoolId, "capabilities"] as const,
  templates: (schoolId: string) => ["reportcards", schoolId, "templates"] as const,
  registry: (schoolId: string, filters: RegistryFilters) => ["reportcards", schoolId, "registry", filters] as const,
  document: (schoolId: string, documentId: string) => ["reportcards", schoolId, "document", documentId] as const,
  requests: (schoolId: string, status: string) => ["reportcards", schoolId, "requests", status] as const,
  familyCapabilities: ["reportcards", "me", "capabilities"] as const,
  mine: (schoolId: string, studentId: string) => ["reportcards", schoolId, "mine", studentId] as const,
  myRequests: (schoolId: string, studentId: string) => ["reportcards", schoolId, "my-requests", studentId] as const,
};

// --- staff reads -------------------------------------------------------------------------------

export const fetchCapabilities = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/documents/capabilities", { params: { path: { schoolId } } }));

export const fetchTemplates = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/documents/templates", { params: { path: { schoolId } } }));

export const fetchRegistry = async (schoolId: string, filters: RegistryFilters, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/documents", {
      params: { path: { schoolId }, query: { ...filters, cursor, limit: DOCUMENTS_PAGE } },
    }),
  );

export const fetchDocument = async (schoolId: string, documentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/documents/{documentId}", { params: { path: { schoolId, documentId } } }));

export const fetchRequests = async (schoolId: string, status?: RequestStatus, cursor?: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/transcript-requests", {
      params: { path: { schoolId }, query: { status, cursor, limit: DOCUMENTS_PAGE } },
    }),
  );

// --- staff writes ------------------------------------------------------------------------------

export const issueReportCards = async (schoolId: string, classId: string, body: ClassIssueRequest, idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/classes/{classId}/report-cards", {
      params: { path: { schoolId, classId } },
      headers: { "Idempotency-Key": idempotencyKey },
      body,
    }),
  );

export const prepareTranscript = async (schoolId: string, studentId: string, body: TranscriptBody, idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/students/{studentId}/transcripts", {
      params: { path: { schoolId, studentId } },
      headers: { "Idempotency-Key": idempotencyKey },
      body,
    }),
  );

export const signDocument = async (schoolId: string, documentId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/documents/{documentId}/sign", { params: { path: { schoolId, documentId } } }));

export const cancelDocument = async (schoolId: string, documentId: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/documents/{documentId}/cancel", { params: { path: { schoolId, documentId } } }));

export const revokeDocument = async (schoolId: string, documentId: string, reasonCode: RevocationReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/documents/{documentId}/revoke", {
      params: { path: { schoolId, documentId } },
      body: { reasonCode },
    }),
  );

export const declineRequest = async (schoolId: string, requestId: string, reasonCode: DeclineReason) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/transcript-requests/{requestId}/decline", {
      params: { path: { schoolId, requestId } },
      body: { reasonCode },
    }),
  );

// --- files (only on a click) -------------------------------------------------------------------

export const downloadPreview = async (schoolId: string, documentId: string): Promise<Blob> =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/documents/{documentId}/preview", {
      params: { path: { schoolId, documentId } },
      parseAs: "blob",
      cache: "no-store",
    }),
  ) as unknown as Blob;

export const downloadPrintData = async (schoolId: string, documentId: string, offsetXMm: number, offsetYMm: number): Promise<Blob> =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/documents/{documentId}/print-data", {
      params: { path: { schoolId, documentId }, query: { offsetXMm, offsetYMm } },
      parseAs: "blob",
      cache: "no-store",
    }),
  ) as unknown as Blob;

/**
 * Downloads an issued PDF: the signed link is asked for on the click (the API audits every read) and followed at once. The API
 * serves it as an attachment, so the page stays where it is and no popup blocker is involved. The link is never kept.
 */
export async function downloadIssuedPdf(mediaId: string): Promise<void> {
  const signed = unwrap(
    await api().GET("/api/v1/media/{id}/url", { params: { path: { id: mediaId }, query: { variant: "ORIGINAL" } }, cache: "no-store" }),
  );
  const link = document.createElement("a");
  link.href = signed.url;
  link.rel = "noopener noreferrer";
  document.body.append(link);
  link.click();
  link.remove();
}

// --- families ----------------------------------------------------------------------------------

/** `studentId` absent: the student asks about themself. */
export const fetchMyDocuments = async (schoolId: string, studentId: string | undefined) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/my-documents", { params: { path: { schoolId }, query: { studentId } } }));

/** The students and schools whose documents the caller reads (own and children's), for the menu. */
export const fetchFamilyCapabilities = async () => unwrap(await api().GET("/api/v1/me/documents/capabilities"));

export const fetchMyRequests = async (schoolId: string, studentId: string | undefined) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/my-transcript-requests", { params: { path: { schoolId }, query: { studentId } } }));

export const requestTranscript = async (schoolId: string, studentId: string | undefined, purpose: TranscriptPurpose, idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/transcript-requests", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": idempotencyKey },
      body: { studentId, purpose },
    }),
  );
