/**
 * Background reports (U-34): calls of the Downloads panel. A job holds a type code, dates, a status and counts: no figure and no
 * name of a person, so it may sit in TanStack memory for a few minutes; the file itself is opened through a short signed link that
 * is never kept (not in a key, a cache, a URL of the page, storage or a log).
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { ReportScope } from "./types";

export const REPORTS_GC_MS = 180_000;

export const rk = {
  all: ["reports"] as const,
  types: (scope: ReportScope) => ["reports", "types", scope.kind === "school" ? scope.schoolId : "platform"] as const,
  jobs: (scope: ReportScope) => ["reports", "jobs", scope.kind === "school" ? scope.schoolId : "platform"] as const,
};

const api = () => getBrowserApi();

export async function fetchTypes(scope: ReportScope) {
  if (scope.kind === "school") {
    return unwrap(await api().GET("/api/v1/schools/{schoolId}/report-jobs/types", { params: { path: { schoolId: scope.schoolId } } }));
  }
  return unwrap(await api().GET("/api/v1/platform/report-jobs/types"));
}

export async function fetchJobs(scope: ReportScope) {
  if (scope.kind === "school") {
    return unwrap(await api().GET("/api/v1/schools/{schoolId}/report-jobs", { params: { path: { schoolId: scope.schoolId }, query: { limit: 50 } } }));
  }
  return unwrap(await api().GET("/api/v1/platform/report-jobs", { params: { query: { limit: 50 } } }));
}

/** Asks for a report. One `Idempotency-Key` per submission (kept by `useSubmit` while it is retried). */
export async function startJob(scope: ReportScope, type: string, parameters: Record<string, string>, idempotencyKey: string) {
  const headers = { "Idempotency-Key": idempotencyKey };
  const body = { type, parameters };
  if (scope.kind === "school") {
    return unwrap(await api().POST("/api/v1/schools/{schoolId}/report-jobs", { params: { path: { schoolId: scope.schoolId } }, headers, body }));
  }
  return unwrap(await api().POST("/api/v1/platform/report-jobs", { headers, body }));
}

export async function cancelJob(jobId: string) {
  return unwrap(await api().POST("/api/v1/report-jobs/{jobId}/cancel", { params: { path: { jobId } } }));
}

export async function removeJob(jobId: string) {
  ensureOk(await api().DELETE("/api/v1/report-jobs/{jobId}", { params: { path: { jobId } } }));
}

/** The short signed link of a ready file (404 once the person lost the report's permission or it expired). */
export async function fetchFileLink(mediaId: string): Promise<string> {
  const answer = unwrap(await api().GET("/api/v1/media/{id}/url", { params: { path: { id: mediaId } } }));
  return answer.url;
}
