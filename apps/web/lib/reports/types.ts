/** Background reports (U-34): the API's types. Ids, dates, codes and counts only; the file is never held here. */
import type { components } from "@school/api-client";

type S = components["schemas"];

export type ReportJob = S["ReportJobView"];
export type ReportType = S["ReportTypeView"];
export type ReportParam = S["ParamView"];
export type JobStatus = ReportJob["status"];
export type ParamKind = ReportParam["kind"];

/** Where a panel lives: one school's workspace, or the platform console. */
export type ReportScope = { kind: "school"; schoolId: string } | { kind: "platform" };

export const ACTIVE_STATUSES: readonly JobStatus[] = ["QUEUED", "RUNNING"];
