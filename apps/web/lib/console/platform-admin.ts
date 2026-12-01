/**
 * Platform administration (M13d, `docs/Safeguarding_Rules.md` S7): account search and locks, the support view and its
 * oversight list, system health, audit counts. What these calls return is personal or sensitive: it is kept in memory only
 * (never storage, never the address bar, titles or logs) and for a short time. Query keys carry ids only, never a searched
 * phone number or e-mail address.
 */
import type { components } from "@school/api-client";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import type { AuditFilterValues } from "./audit-filters";
import { auditApiQuery } from "./audit-filters";
import { PAGE_SIZE } from "./queries";

type S = components["schemas"];

export type UserSummary = S["PlatformUserSummary"];
export type LockHistoryItem = S["AccountLockHistoryItem"];
export type LockState = S["AccountLockState"];
export type SupportSession = S["SupportSession"];
export type SupportAccountView = S["SupportAccountView"];
export type SupportOversight = S["SupportSessionOversight"];
export type HealthOverview = S["PlatformHealthOverview"];
export type JobStatus = S["PlatformJobStatus"];
export type AuditActionCount = S["AuditActionCount"];

export type LockReason = S["AccountLockRequest"]["reasonCode"];
export type SupportReason = S["SupportSessionOpenRequest"]["reasonCode"];

/** The reasons an administrator may give for a lock (MODERATION_CASE is only written by a case decision). */
export const LOCK_REASONS: readonly LockReason[] = ["SAFEGUARDING", "ABUSE", "COMPROMISED", "SCHOOL_REQUEST", "LEGAL", "OTHER"];
export const SUPPORT_REASONS: readonly SupportReason[] = ["SIGN_IN_PROBLEM", "NOTIFICATIONS", "SCHOOL_REQUEST", "ACCOUNT_STATUS", "OTHER"];

/** How long what these screens read stays in memory after the screen is left. */
export const PLATFORM_GC_MS = 60_000;

export const pak = {
  lockHistory: (userId: string) => ["platform-admin", "lock-history", userId] as const,
  mySessions: ["platform-admin", "support", "mine"] as const,
  account: (sessionId: string) => ["platform-admin", "support", "account", sessionId] as const,
  oversight: (filters: object) => ["platform-admin", "support", "oversight", filters] as const,
  health: ["platform-admin", "health"] as const,
  auditCounts: (filters: object) => ["platform-admin", "audit-counts", filters] as const,
};

const api = () => getBrowserApi();

/** Exactly one criterion; `country` only goes with a phone number. */
export type UserSearchQuery =
  | { phone: string; country?: string }
  | { email: string }
  | { id: string };

/** POST: the phone number, e-mail address or id travels in the body, never in a URL (proxies and access logs keep URLs). */
export async function searchUser(query: UserSearchQuery): Promise<UserSummary> {
  return unwrap(await api().POST("/api/v1/platform/users/search", { body: query }));
}

export async function fetchLockHistory(userId: string, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/platform/users/{userId}/lock-history", {
      params: { path: { userId }, query: { cursor, limit: PAGE_SIZE } },
    }),
  );
}

export async function fetchMySessions(): Promise<SupportSession[]> {
  return unwrap(await api().GET("/api/v1/platform/support/sessions/mine"));
}

export async function fetchSupportAccount(sessionId: string): Promise<SupportAccountView> {
  return unwrap(
    await api().GET("/api/v1/platform/support/sessions/{sessionId}/account", { params: { path: { sessionId } } }),
  );
}

export interface OversightFilters {
  agentId?: string;
  targetUserId?: string;
  from?: string;
  to?: string;
}

export async function fetchOversight(filters: OversightFilters, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/platform/support/sessions", { params: { query: { ...filters, cursor, limit: PAGE_SIZE } } }),
  );
}

export async function fetchHealth(): Promise<HealthOverview> {
  return unwrap(await api().GET("/api/v1/platform/health/overview"));
}

export async function fetchAuditCounts(filters: AuditFilterValues): Promise<AuditActionCount[]> {
  const { actionPrefix, schoolId, from, to } = auditApiQuery(filters);
  return unwrap(await api().GET("/api/v1/platform/audit-logs/counts", { params: { query: { actionPrefix, schoolId, from, to } } }));
}
