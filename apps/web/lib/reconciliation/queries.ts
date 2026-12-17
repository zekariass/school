/**
 * The reconciliation calls (M29), for platform finance only. Discrepancies, runs and payments carry amounts and references (no payer): they
 * live in TanStack memory only under the `rc` keys (ids and codes), with `RECONCILIATION_GC_MS`, never in a URL (ids only), storage, a title
 * or a log. A reference typed to find a payment goes once in a POST body from a `useMutation({ gcTime: 0 })` and is kept only in the
 * component's state; the reversal and "run now" are creates with an `Idempotency-Key` (`useSubmit`).
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import type { DiscrepancyKind, DiscrepancyStatus, IgnoreCode, ResolveCode, ReversalReason } from "./core";

type S = components["schemas"];

/** The fields the API always sends (records built from NOT NULL columns); the generated schemas mark every field optional. */
type Always<T, K extends keyof T> = Omit<T, K> & { [P in K]-?: NonNullable<T[P]> };

export type Discrepancy = Always<
  S["PaymentDiscrepancy"],
  | "id"
  | "paymentId"
  | "providerCode"
  | "kind"
  | "source"
  | "ourStatus"
  | "ourVerification"
  | "ourAmountMinor"
  | "ourCurrencyCode"
  | "detectedAt"
  | "lastSeenAt"
  | "seenCount"
  | "status"
>;
export type Payment = Always<
  S["ReconciledPayment"],
  "id" | "payableType" | "payableId" | "countryCode" | "providerCode" | "status" | "verificationStatus" | "amountMinor" | "currencyCode" | "merchantReference" | "initiatedAt"
>;
export type DiscrepancyDetail = { discrepancy: Discrepancy; payment: Payment; history: Discrepancy[] };
export type Preview = { payment: Payment; allowed: boolean; refusalCode?: string; refusalMessage?: string; effects: string[] };
export type Run = Always<
  S["PaymentReconciliationRun"],
  "id" | "trigger" | "windowFrom" | "windowTo" | "status" | "checked" | "applied" | "discrepancies" | "providerErrors" | "deferred" | "requestedAt"
>;
export type Overview = Always<S["PaymentReconciliationOverview"], "enabled" | "windowDays" | "openDiscrepancies" | "openByKind">;

type Page<T> = { items: T[]; nextCursor?: string };
const page = <T>(answer: { items?: unknown[]; nextCursor?: string }) => answer as Page<T>;

/** Finance data: three minutes in memory after its screen is left, never persisted. */
export const RECONCILIATION_GC_MS = 3 * 60_000;
export const RECONCILIATION_PAGE = 25;

const api = () => getBrowserApi();

/** Query keys: ids and codes only. */
export const rc = {
  all: ["reconciliation"] as const,
  overview: ["reconciliation", "overview"] as const,
  runs: ["reconciliation", "runs"] as const,
  discrepancies: (status: DiscrepancyStatus | "", kind: DiscrepancyKind | "") => ["reconciliation", "discrepancies", status, kind] as const,
  discrepancy: (id: string) => ["reconciliation", "discrepancy", id] as const,
  preview: (paymentId: string) => ["reconciliation", "preview", paymentId] as const,
};

export const fetchOverview = async () => unwrap(await api().GET("/api/v1/platform/payments/reconciliation")) as Overview;

export const fetchRuns = async (cursor?: string, limit = RECONCILIATION_PAGE) =>
  page<Run>(unwrap(await api().GET("/api/v1/platform/payments/reconciliation/runs", { params: { query: { cursor, limit } } })));

/** Asks for a run now; one `Idempotency-Key` per press (kept while the same request is retried). */
export const requestRun = async (idempotencyKey: string) =>
  unwrap(await api().POST("/api/v1/platform/payments/reconciliation/runs", { headers: { "Idempotency-Key": idempotencyKey } })) as Run;

export const fetchDiscrepancies = async (status: DiscrepancyStatus | "", kind: DiscrepancyKind | "", cursor?: string, limit = RECONCILIATION_PAGE) =>
  page<Discrepancy>(
    unwrap(
      await api().GET("/api/v1/platform/payments/discrepancies", {
        params: { query: { status: status || undefined, kind: kind || undefined, cursor, limit } },
      }),
    ),
  );

export const fetchDiscrepancy = async (discrepancyId: string) =>
  unwrap(await api().GET("/api/v1/platform/payments/discrepancies/{discrepancyId}", { params: { path: { discrepancyId } } })) as DiscrepancyDetail;

export const resolveDiscrepancy = async (discrepancyId: string, resolutionCode: ResolveCode, reference?: string) =>
  unwrap(
    await api().POST("/api/v1/platform/payments/discrepancies/{discrepancyId}/resolve", {
      params: { path: { discrepancyId } },
      body: { resolutionCode, reference },
    }),
  );

export const ignoreDiscrepancy = async (discrepancyId: string, reasonCode: IgnoreCode) =>
  unwrap(await api().POST("/api/v1/platform/payments/discrepancies/{discrepancyId}/ignore", { params: { path: { discrepancyId } }, body: { reasonCode } }));

/** Finds a payment by an exact reference, sent in the body (never a URL or a query key); call it only from a mutation. */
export const lookupPayment = async (reference: string) =>
  unwrap(await api().POST("/api/v1/platform/payments/lookup", { body: { reference }, cache: "no-store" })) as Payment;

export const fetchPreview = async (paymentId: string) =>
  unwrap(await api().GET("/api/v1/platform/payments/{paymentId}/reversal", { params: { path: { paymentId } }, cache: "no-store" })) as Preview;

export const reversePayment = async (
  paymentId: string,
  body: { reasonCode: ReversalReason; providerReference: string; discrepancyId?: string },
  idempotencyKey: string,
) =>
  unwrap(
    await api().POST("/api/v1/platform/payments/{paymentId}/reversal", {
      params: { path: { paymentId } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );
