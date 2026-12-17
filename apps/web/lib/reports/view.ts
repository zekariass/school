import { ACTIVE_STATUSES, type ReportJob, type ReportParam, type ReportType } from "./types";

/** How often the list is asked again while a job is queued or running. */
export const POLL_MS = 3_000;

export function isActive(job: Pick<ReportJob, "status">): boolean {
  return ACTIVE_STATUSES.includes(job.status);
}

/** Poll while any job is waiting or running; stop when all are over. */
export function pollInterval(jobs: readonly Pick<ReportJob, "status">[] | undefined): number | false {
  return jobs?.some(isActive) ? POLL_MS : false;
}

/** The file may be fetched: the API sent its id (only while COMPLETED and not expired) and the expiry is still ahead. */
export function canDownload(job: Pick<ReportJob, "status" | "mediaId" | "expiresAt">, now: number): boolean {
  return job.status === "COMPLETED" && !!job.mediaId && (!job.expiresAt || Date.parse(job.expiresAt) > now);
}

/** Whole days left until the file is deleted (at least 0), or null when there is no expiry. */
export function daysLeft(job: Pick<ReportJob, "expiresAt">, now: number): number | null {
  if (!job.expiresAt) return null;
  return Math.max(0, Math.ceil((Date.parse(job.expiresAt) - now) / 86_400_000));
}

/** Only dates and years are typed in the panel; ids and codes are for the screens that start a report with context. */
export function typedParams(type: Pick<ReportType, "parameters">): ReportParam[] {
  return type.parameters.filter((p) => p.kind === "DATE" || p.kind === "YEAR");
}

/** What is sent: the typed values that are not blank (the API completes the rest and checks them). */
export function buildParameters(type: Pick<ReportType, "parameters">, values: Record<string, string>): Record<string, string> {
  const out: Record<string, string> = {};
  for (const p of typedParams(type)) {
    const value = (values[p.name] ?? "").trim();
    if (value) out[p.name] = value;
  }
  return out;
}

/** A required parameter that is still empty, or a range that runs backwards: the start button waits (the API decides anyway). */
export function formProblem(type: Pick<ReportType, "parameters">, values: Record<string, string>): "missing" | "range" | null {
  for (const p of typedParams(type)) {
    if (p.required && !(values[p.name] ?? "").trim()) return "missing";
  }
  const from = values.from;
  const to = values.to;
  if (from && to && Date.parse(to) < Date.parse(from)) return "range";
  return null;
}

/** The share of rows done, when the report knows its total (the API's own percentage). */
export function progressOf(job: Pick<ReportJob, "status" | "progressPercent">): number | null {
  if (job.status === "COMPLETED") return 100;
  return typeof job.progressPercent === "number" ? job.progressPercent : null;
}

/** The report a 413 problem points to (`backgroundReport`), when the API named one. */
export function backgroundReportOf(problem: unknown): string | null {
  if (typeof problem !== "object" || problem === null) return null;
  const value = (problem as Record<string, unknown>).backgroundReport;
  return typeof value === "string" && /^[A-Z][A-Z0-9_]{1,63}$/.test(value) ? value : null;
}
