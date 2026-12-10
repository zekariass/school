/** Pure formatting and ordering for the system health screen (no ids or personal data in the answer). */
import type { HealthOverview, JobStatus } from "./platform-admin";

/** The screen refreshes this often while it is visible. */
export const HEALTH_POLL_MS = 60_000;

export type JobHealth = "never" | "running" | "ok" | "failing";

/** A job that has never run is not a failure; one whose last run failed is. */
export function jobHealth(job: JobStatus): JobHealth {
  if (job.running) return "running";
  if (job.lastOutcome === "FAILURE") return "failing";
  if (job.lastOutcome === "SUCCESS") return "ok";
  return "never";
}

const RANK: Record<JobHealth, number> = { failing: 0, running: 1, ok: 2, never: 3 };

/** Failing jobs first, then by name. */
export function sortJobs(jobs: readonly JobStatus[]): JobStatus[] {
  return [...jobs].sort((a, b) => RANK[jobHealth(a)] - RANK[jobHealth(b)] || a.name.localeCompare(b.name));
}

/** "850 ms", "2.4 s", "3 min 5 s", "1 h 2 min"; an unknown duration is an en dash. */
export function formatDuration(ms: number | null | undefined): string {
  if (ms == null || !Number.isFinite(ms) || ms < 0) return "–";
  if (ms < 1000) return `${Math.round(ms)} ms`;
  if (ms < 10_000) return `${(ms / 1000).toFixed(1)} s`;
  const seconds = Math.round(ms / 1000);
  if (seconds < 60) return `${seconds} s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} min ${seconds % 60} s`;
  return `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
}

/** Everything the screen counts as "needs a look". */
export function attention(health: HealthOverview): { notReady: string[]; failingJobs: number; failedDeliveries24h: number; incompletePublications: number; failedImports: number; openSmsAlerts: number } {
  const notReady = Object.entries(health.readiness)
    .filter(([, state]) => state !== "UP")
    .map(([name]) => name);
  return {
    notReady,
    failingJobs: health.jobs.filter((j) => jobHealth(j) === "failing").length,
    failedDeliveries24h: health.failedDeliveries.reduce((sum, d) => sum + d.last24Hours, 0),
    incompletePublications: health.eventPublications.incomplete,
    failedImports: health.imports.failedLast7Days,
    openSmsAlerts: health.sms.openAlerts.reduce((sum, a) => sum + a.count, 0),
  };
}

export function needsAttention(health: HealthOverview): boolean {
  const a = attention(health);
  return a.notReady.length > 0 || a.failingJobs > 0 || a.failedDeliveries24h > 0 || a.incompletePublications > 0 || a.failedImports > 0 || a.openSmsAlerts > 0;
}
