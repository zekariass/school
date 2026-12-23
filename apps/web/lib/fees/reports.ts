import { isProblemDetail, type components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, retryAfterOf, unwrap } from "@/lib/api-error";
import { stepUpFetch } from "@/lib/step-up";

/**
 * The fee reports (M31d). Every figure is the API's: nothing is added, split or filtered here. Addresses carry ids, dates
 * and a year only, never a name or an amount.
 */
type S = components["schemas"];

export type ReportAccess = S["FeeReportAccessView"];
export type ArrearsReport = S["FeeArrearsReport"];
export type AgeBucket = S["FeeArrearsRow"]["bucket"];
export type CollectionReport = S["FeeCollectionReport"];
export type CollectionRow = S["FeeCollectionRow"];
export type CashBook = S["FeeCashBook"];
export type CashEntry = S["FeeCashBookEntry"];
export type ReceiptRegister = S["FeeReceiptRegister"];
export type StudentStatementReport = S["FeeStudentStatementReport"];
export type MovementKind = S["FeeStatementReportMovement"]["kind"];

export type ReportKind = "arrears" | "collections" | "cashBook" | "register";
export const REPORT_KINDS: readonly ReportKind[] = ["arrears", "collections", "cashBook", "register"];
export const AGE_BUCKETS: readonly AgeBucket[] = ["NOT_DUE", "DAYS_1_30", "DAYS_31_60", "DAYS_61_90", "DAYS_OVER_90"];
export const CASH_KINDS: readonly CashEntry["kind"][] = ["RECEIVED", "RETURNED"];
export const CASH_STATUSES: readonly CashEntry["status"][] = ["VERIFIED", "VOIDED"];
export const MOVEMENT_KINDS: readonly MovementKind[] = ["PAYMENT", "CREDIT_USED", "CREDIT_RETURNED"];

/** The amount of each age in a row of totals. */
export const BUCKET_FIELD = {
  NOT_DUE: "notDueMinor",
  DAYS_1_30: "days1To30Minor",
  DAYS_31_60: "days31To60Minor",
  DAYS_61_90: "days61To90Minor",
  DAYS_OVER_90: "daysOver90Minor",
} as const satisfies Record<AgeBucket, keyof S["FeeArrearsTotals"]>;

export const MAX_RANGE_DAYS = 400;

export interface Period {
  from: string;
  to: string;
}

/** Empty means "the API's default" (the last 30 days); otherwise the order and the length the API accepts. */
export function isValidPeriod({ from, to }: Period): boolean {
  if (!from || !to) return true;
  const days = (Date.parse(to) - Date.parse(from)) / 86_400_000;
  return days >= 0 && days <= MAX_RANGE_DAYS;
}

const periodQuery = ({ from, to }: Period) => ({ ...(from ? { from } : {}), ...(to ? { to } : {}) });

const api = () => getBrowserApi();
const path = (schoolId: string) => ({ path: { schoolId } });
const page = (cursor: string | undefined) => (cursor ? { cursor } : {});

export async function fetchReportAccess(schoolId: string) {
  return unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/reports", { params: path(schoolId) }));
}

/** Whether the fee reports answer for this person at this school (the feature is on and the API allows them). */
export async function fetchReportsAvailable(schoolId: string): Promise<boolean> {
  try {
    await fetchReportAccess(schoolId);
    return true;
  } catch (error) {
    if (error instanceof ApiRequestError && (error.status === 403 || error.status === 404)) return false;
    throw error;
  }
}

export async function fetchArrears(schoolId: string, cursor?: string) {
  return unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/reports/arrears", { params: { ...path(schoolId), query: { limit: 50, ...page(cursor) } } }));
}

export async function fetchCollections(schoolId: string, period: Period) {
  return unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/reports/collections", { params: { ...path(schoolId), query: periodQuery(period) } }));
}

export async function fetchCashBook(schoolId: string, period: Period, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/reports/cash-book", { params: { ...path(schoolId), query: { limit: 50, ...periodQuery(period), ...page(cursor) } } }),
  );
}

export async function fetchReceiptRegister(schoolId: string, year: number | undefined, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/reports/receipt-register", {
      params: { ...path(schoolId), query: { limit: 50, ...(year ? { year } : {}), ...page(cursor) } },
    }),
  );
}

export async function fetchStatementReport(schoolId: string, studentId: string) {
  return unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/reports/students/{studentId}/statement", { params: { path: { schoolId, studentId } } }));
}

/** A CSV as a Blob through the BFF, never cached. A refusal throws with the API's problem (and `Retry-After` for 429). */
async function downloadCsv(schoolId: string, file: string, query: Record<string, string> = {}): Promise<Blob> {
  const search = new URLSearchParams(query).toString();
  const response = await stepUpFetch(
    `${window.location.origin}/api/bff/api/v1/schools/${encodeURIComponent(schoolId)}/fees/reports/${file}${search ? `?${search}` : ""}`,
    { cache: "no-store", headers: { Accept: "text/csv, application/problem+json", "Accept-Language": document.documentElement.lang || "en" } },
  );
  if (!response.ok) {
    let problem: unknown;
    try {
      problem = await response.json();
    } catch {
      problem = undefined;
    }
    throw new ApiRequestError(response.status, isProblemDetail(problem) ? problem : undefined, retryAfterOf(response));
  }
  return response.blob();
}

export const downloadArrearsCsv = (schoolId: string) => downloadCsv(schoolId, "arrears.csv");
export const downloadCollectionsCsv = (schoolId: string, period: Period) => downloadCsv(schoolId, "collections.csv", periodQuery(period));
export const downloadCashBookCsv = (schoolId: string, period: Period) => downloadCsv(schoolId, "cash-book.csv", periodQuery(period));
export const downloadRegisterCsv = (schoolId: string, year: number) => downloadCsv(schoolId, "receipt-register.csv", { year: String(year) });
export const downloadStatementCsv = (schoolId: string, studentId: string) => downloadCsv(schoolId, `students/${encodeURIComponent(studentId)}/statement.csv`);
