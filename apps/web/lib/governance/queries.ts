/**
 * Data governance (M21a): calls of the three screens. What they read names people (who filed, who is held, notes, subjects of
 * requests): it lives in TanStack memory only, briefly (lists with notes and subjects `gcTime` 0), and never in storage, an
 * address, a title, a toast or a log. Keys hold ids and filters only.
 */
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, ensureOk, retryAfterOf, unwrap } from "@/lib/api-error";
import { readProblem } from "@/lib/problem";
import type { HoldReason, HoldTargetType, ReasonCode, StoredStatus } from "./types";
import { stepUpFetch } from "@/lib/step-up";

/** How long retention policies (codes and numbers, no person) stay in memory after the screen is left. */
export const GOVERNANCE_GC_MS = 60_000;
/** The page size of the lists ("Load more"). */
export const GOVERNANCE_PAGE = 20;

/** The holds shown: those in force, or all of them (lifted ones too). */
export type HoldFilter = "ACTIVE" | "ALL";
/** A school's requests: those waiting for its decision, or all it was asked about. */
export type RequestFilter = "PENDING" | "ALL";

export const gk = {
  mine: ["governance", "mine"] as const,
  schoolPolicies: (schoolId: string) => ["governance", "school", schoolId, "policies"] as const,
  schoolHolds: (schoolId: string, filter: HoldFilter) => ["governance", "school", schoolId, "holds", filter] as const,
  schoolHoldsAll: (schoolId: string) => ["governance", "school", schoolId, "holds"] as const,
  schoolRequests: (schoolId: string, filter: RequestFilter) => ["governance", "school", schoolId, "requests", filter] as const,
  schoolRequestsAll: (schoolId: string) => ["governance", "school", schoolId, "requests"] as const,
  platformPolicies: ["governance", "platform", "policies"] as const,
  platformHolds: (filter: HoldFilter) => ["governance", "platform", "holds", filter] as const,
  platformHoldsAll: ["governance", "platform", "holds"] as const,
  platformRequests: (status: StoredStatus | "") => ["governance", "platform", "requests", status] as const,
  platformRequestsAll: ["governance", "platform", "requests"] as const,
  platformRequest: (requestId: string) => ["governance", "platform", "request", requestId] as const,
};

const api = () => getBrowserApi();

// --- the person's side -----------------------------------------------------------------------------------------------

export async function fetchMyRequests(cursor?: string) {
  return unwrap(await api().GET("/api/v1/me/data-requests", { params: { query: { cursor, limit: GOVERNANCE_PAGE } } }));
}

/** Files a request. `subjectUserId` is absent for the person themself. One `Idempotency-Key` per submission. */
export async function createRequest(type: "EXPORT" | "ERASURE", subjectUserId: string | undefined, idempotencyKey: string) {
  return unwrap(
    await api().POST("/api/v1/me/data-requests", {
      headers: { "Idempotency-Key": idempotencyKey },
      body: { type, ...(subjectUserId ? { subjectUserId } : {}) },
    }),
  );
}

export async function cancelRequest(requestId: string) {
  return unwrap(await api().POST("/api/v1/me/data-requests/{requestId}/cancel", { params: { path: { requestId } } }));
}

/**
 * Saves the archive of a READY export as a file, from a button press. It is assembled by the API at this moment, never
 * kept: not in the cache, not in a URL and not in memory beyond the save (the browser's own copy is the person's).
 */
export async function downloadExport(requestId: string, fileName: string): Promise<void> {
  const response = await stepUpFetch(`${window.location.origin}/api/bff/api/v1/me/data-requests/${encodeURIComponent(requestId)}/export`, {
    method: "GET",
    cache: "no-store",
    headers: { Accept: "application/json, application/problem+json", "Accept-Language": document.documentElement.lang || "en" },
  });
  if (!response.ok) throw new ApiRequestError(response.status, (await readProblem(response)) ?? undefined, retryAfterOf(response));
  const blob = await response.blob();
  const url = URL.createObjectURL(blob);
  try {
    const link = document.createElement("a");
    link.href = url;
    link.download = fileName;
    link.rel = "noopener";
    link.hidden = true;
    document.body.appendChild(link);
    link.click();
    link.remove();
  } finally {
    setTimeout(() => URL.revokeObjectURL(url), 0);
  }
}

// --- a school's side -------------------------------------------------------------------------------------------------

export async function fetchSchoolPolicies(schoolId: string) {
  return unwrap(await api().GET("/api/v1/schools/{schoolId}/data-governance/retention-policies", { params: { path: { schoolId } } }));
}

export async function fetchSchoolHolds(schoolId: string, filter: HoldFilter, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/schools/{schoolId}/data-governance/legal-holds", {
      params: { path: { schoolId }, query: { ...(filter === "ACTIVE" ? { active: true } : {}), cursor, limit: GOVERNANCE_PAGE } },
    }),
  );
}

export interface HoldBody {
  targetType: HoldTargetType;
  targetId: string;
  reasonCode: HoldReason;
  note?: string;
}

export async function placeSchoolHold(schoolId: string, body: HoldBody, idempotencyKey: string) {
  return unwrap(
    await api().POST("/api/v1/schools/{schoolId}/data-governance/legal-holds", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": idempotencyKey },
      body,
    }),
  );
}

export async function releaseSchoolHold(schoolId: string, holdId: string) {
  return unwrap(
    await api().POST("/api/v1/schools/{schoolId}/data-governance/legal-holds/{holdId}/release", { params: { path: { schoolId, holdId } } }),
  );
}

export async function fetchSchoolRequests(schoolId: string, filter: RequestFilter, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/schools/{schoolId}/data-governance/requests", {
      params: { path: { schoolId }, query: { ...(filter === "PENDING" ? { pending: true } : {}), cursor, limit: GOVERNANCE_PAGE } },
    }),
  );
}

export async function decideSchoolRequest(schoolId: string, requestId: string, decision: "APPROVE" | "REFUSE", reasonCode?: ReasonCode) {
  return unwrap(
    await api().POST("/api/v1/schools/{schoolId}/data-governance/requests/{requestId}/decision", {
      params: { path: { schoolId, requestId } },
      body: { decision, ...(reasonCode ? { reasonCode } : {}) },
    }),
  );
}

// --- the platform's side ---------------------------------------------------------------------------------------------

export async function fetchPlatformPolicies() {
  return unwrap(await api().GET("/api/v1/platform/data-governance/retention-policies"));
}

export interface PolicyBody {
  scopeType: "PLATFORM" | "COUNTRY" | "SCHOOL";
  category: string;
  action: "DELETE" | "ANONYMIZE";
  retentionDays: number;
  legallyReviewed: boolean;
  countryCode?: string;
  schoolId?: string;
}

export async function setPolicy(body: PolicyBody) {
  return unwrap(await api().PUT("/api/v1/platform/data-governance/retention-policies", { body }));
}

export async function removePolicy(policyId: string) {
  ensureOk(await api().DELETE("/api/v1/platform/data-governance/retention-policies/{policyId}", { params: { path: { policyId } } }));
}

export async function fetchPlatformHolds(filter: HoldFilter, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/platform/data-governance/legal-holds", {
      params: { query: { ...(filter === "ACTIVE" ? { active: true } : {}), cursor, limit: GOVERNANCE_PAGE } },
    }),
  );
}

export async function placePlatformHold(body: HoldBody, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/platform/data-governance/legal-holds", { headers: { "Idempotency-Key": idempotencyKey }, body }));
}

export async function releasePlatformHold(holdId: string) {
  return unwrap(await api().POST("/api/v1/platform/data-governance/legal-holds/{holdId}/release", { params: { path: { holdId } } }));
}

export async function fetchPlatformRequests(status: StoredStatus | "", cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/platform/data-governance/requests", {
      params: { query: { ...(status ? { status } : {}), cursor, limit: GOVERNANCE_PAGE } },
    }),
  );
}

export async function fetchPlatformRequest(requestId: string) {
  return unwrap(await api().GET("/api/v1/platform/data-governance/requests/{requestId}", { params: { path: { requestId } } }));
}

export async function decidePlatformRequest(requestId: string, decision: "APPROVE" | "REFUSE" | "RESUME", reasonCode?: ReasonCode) {
  return unwrap(
    await api().POST("/api/v1/platform/data-governance/requests/{requestId}/decision", {
      params: { path: { requestId } },
      body: { decision, ...(reasonCode ? { reasonCode } : {}) },
    }),
  );
}
