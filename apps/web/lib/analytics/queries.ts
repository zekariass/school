/**
 * Release-gate analytics (M14a, D44): school-level aggregates only (names, codes, dates and numbers), no person. Query keys
 * carry ids and ISO dates only. The answers are cached briefly in memory and never stored.
 */
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { PLATFORM_GC_MS } from "@/lib/console/platform-admin";
import { apiQuery, type RangeFilters, type ReleaseGateFilters } from "./weeks";
import type { ReleaseGateReport } from "./shape";

export const ANALYTICS_GC_MS = PLATFORM_GC_MS;

export const analyticsKeys = {
  platform: (filters: ReleaseGateFilters) => ["analytics", "release-gates", apiQuery(filters)] as const,
  school: (schoolId: string, range: RangeFilters) => ["analytics", "school", schoolId, apiQuery(range)] as const,
};

/** `GET /platform/analytics/release-gates`: all schools added up, or one school (`platform.analytics.read`). */
export async function fetchReleaseGates(filters: ReleaseGateFilters): Promise<ReleaseGateReport> {
  return unwrap(await getBrowserApi().GET("/api/v1/platform/analytics/release-gates", { params: { query: apiQuery(filters) } }));
}

/** `GET /schools/{id}/analytics/summary`: the school's own weekly figures (`school.settings.manage`). */
export async function fetchSchoolSummary(schoolId: string, range: RangeFilters): Promise<ReleaseGateReport> {
  const { from, to } = apiQuery(range);
  return unwrap(
    await getBrowserApi().GET("/api/v1/schools/{schoolId}/analytics/summary", {
      params: { path: { schoolId }, query: { from, to } },
    }),
  );
}
