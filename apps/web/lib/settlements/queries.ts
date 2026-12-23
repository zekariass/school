/**
 * The school payout calls (D46), for the school's finance pages and the platform console. Balances, statements and payouts are the school's
 * money: they live in TanStack memory only under the `sp` keys (`SETTLEMENT_GC_MS`), never in a URL (ids only), storage, a title or a log.
 * **An account number** is sent once when registering (a `useMutation({ gcTime: 0 })`, no `Idempotency-Key`: the API keeps no copy of the
 * body) and read in full only by platform finance on a button press (`fetchAccountNumber`, `cache: "no-store"`, never a query).
 */
import { isProblemDetail, type components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, retryAfterOf, unwrap } from "@/lib/api-error";
import type { AccountRejectReason, AccountStatus, PayoutFailReason, PayoutRejectReason, PayoutStatus } from "./core";
import { stepUpFetch } from "@/lib/step-up";

type S = components["schemas"];

/**
 * The generated schemas mark every field optional (the API leaves out nulls); these are the fields the API always sends for each answer
 * (records built from NOT NULL columns), so the screens need no guesses. Fields that may be absent stay optional.
 */
type Always<T, K extends keyof T> = Omit<T, K> & { [P in K]-?: NonNullable<T[P]> };

export type Overview = Always<S["SchoolSettlementOverview"], "enabled" | "schoolId">;
export type Account = Always<
  S["SchoolPayoutAccount"],
  "id" | "schoolId" | "schoolName" | "bankName" | "accountMasked" | "status" | "createdAt"
>;
export type Entry = Always<S["SchoolSettlementEntry"], "id" | "entryType" | "amountMinor" | "currencyCode" | "occurredAt" | "availableAt">;
export type Payout = Always<
  S["SchoolPayout"],
  | "id"
  | "schoolId"
  | "schoolName"
  | "accountId"
  | "accountMasked"
  | "bankName"
  | "countryCode"
  | "currencyCode"
  | "amountMinor"
  | "cutoffAt"
  | "lineCount"
  | "status"
  | "createdAt"
>;
export type Line = Always<S["SchoolPayoutLine"], "entryId" | "entryType" | "amountMinor" | "currencyCode" | "occurredAt" | "availableAt">;
export type Balance = Always<
  S["SchoolSettlementBalance"],
  "schoolId" | "schoolName" | "countryCode" | "currencyCode" | "pendingMinor" | "availableMinor" | "payableNowMinor" | "inOpenPayoutMinor"
>;
export type AccountRequest = S["SchoolPayoutAccountRequest"];

/** A keyset page of the module's answers, with the typed rows above. */
type Page<T> = { items: T[]; nextCursor?: string };
const page = <T>(answer: { items: unknown[]; nextCursor?: string }) => answer as Page<T>;

/** Money of a school: three minutes in memory after its screen is left, never persisted. */
export const SETTLEMENT_GC_MS = 3 * 60_000;
export const SETTLEMENT_PAGE = 25;

const api = () => getBrowserApi();

/** Query keys: ids and codes only. */
export const sp = {
  all: ["settlements"] as const,
  overview: (schoolId: string) => ["settlements", "school", schoolId, "overview"] as const,
  entries: (schoolId: string) => ["settlements", "school", schoolId, "entries"] as const,
  payouts: (schoolId: string) => ["settlements", "school", schoolId, "payouts"] as const,
  payout: (schoolId: string, payoutId: string) => ["settlements", "school", schoolId, "payout", payoutId] as const,
  lines: (scope: string, payoutId: string) => ["settlements", scope, "lines", payoutId] as const,
  balances: (owing: boolean) => ["settlements", "platform", "balances", owing] as const,
  queue: (status: PayoutStatus | "") => ["settlements", "platform", "payouts", status] as const,
  platformPayout: (payoutId: string) => ["settlements", "platform", "payout", payoutId] as const,
  accounts: (status: AccountStatus | "") => ["settlements", "platform", "accounts", status] as const,
};

// --- the school ------------------------------------------------------------------------------------------

export const fetchOverview = async (schoolId: string) => (unwrap(await api().GET("/api/v1/schools/{schoolId}/payouts/overview", { params: { path: { schoolId } } }))) as Overview;

export const fetchEntries = async (schoolId: string, cursor?: string, limit = SETTLEMENT_PAGE) => page<Entry>(unwrap(await api().GET("/api/v1/schools/{schoolId}/payouts/entries", { params: { path: { schoolId }, query: { cursor, limit } } })));

export const fetchSchoolPayouts = async (schoolId: string, cursor?: string, limit = SETTLEMENT_PAGE) => page<Payout>(unwrap(await api().GET("/api/v1/schools/{schoolId}/payouts", { params: { path: { schoolId }, query: { cursor, limit } } })));

export const fetchSchoolPayout = async (schoolId: string, payoutId: string) => (unwrap(await api().GET("/api/v1/schools/{schoolId}/payouts/{payoutId}", { params: { path: { schoolId, payoutId } } }))) as Payout;

export const fetchSchoolPayoutLines = async (schoolId: string, payoutId: string, cursor?: string, limit = 50) => page<Line>(unwrap(
    await api().GET("/api/v1/schools/{schoolId}/payouts/{payoutId}/lines", { params: { path: { schoolId, payoutId }, query: { cursor, limit } } }),
  ));

/** Registers the school's account; the number goes in the body once and is never kept here. */
export const registerAccount = async (schoolId: string, body: AccountRequest) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/payouts/account", { params: { path: { schoolId } }, body }));

/** A CSV through the BFF as a Blob, never cached. A refusal throws with the API's problem (and `Retry-After` for 429). */
async function downloadCsv(path: string): Promise<Blob> {
  const response = await stepUpFetch(`${window.location.origin}/api/bff${path}`, {
    cache: "no-store",
    headers: { Accept: "text/csv, application/problem+json", "Accept-Language": document.documentElement.lang || "en" },
  });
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

export const downloadStatementCsv = (schoolId: string, payoutId: string) =>
  downloadCsv(`/api/v1/schools/${encodeURIComponent(schoolId)}/payouts/${encodeURIComponent(payoutId)}/statement.csv`);

// --- platform finance --------------------------------------------------------------------------------------

export const fetchBalances = async (owing: boolean, cursor?: string, limit = SETTLEMENT_PAGE) => page<Balance>(unwrap(await api().GET("/api/v1/platform/school-payouts/balances", { params: { query: { owing, cursor, limit } } })));

export const downloadBalancesCsv = (owing: boolean) => downloadCsv(`/api/v1/platform/school-payouts/balances.csv?owing=${owing}`);

export const fetchAccounts = async (status: AccountStatus | "", cursor?: string, limit = SETTLEMENT_PAGE) => page<Account>(unwrap(
    await api().GET("/api/v1/platform/school-payouts/accounts", { params: { query: { status: status || undefined, cursor, limit } } }),
  ));

/** The full number of an account waiting for its check: audited and never cached; call it only from a mutation on a button press. */
export async function fetchAccountNumber(accountId: string) {
  return unwrap(
    await api().GET("/api/v1/platform/school-payouts/accounts/{accountId}/number", { params: { path: { accountId } }, cache: "no-store" }),
  );
}

export const verifyAccount = async (accountId: string) =>
  unwrap(await api().POST("/api/v1/platform/school-payouts/accounts/{accountId}/verify", { params: { path: { accountId } } }));

export const rejectAccount = async (accountId: string, reasonCode: AccountRejectReason) =>
  unwrap(await api().POST("/api/v1/platform/school-payouts/accounts/{accountId}/reject", { params: { path: { accountId } }, body: { reasonCode } }));

export const fetchQueue = async (status: PayoutStatus | "", cursor?: string, limit = SETTLEMENT_PAGE) => page<Payout>(unwrap(await api().GET("/api/v1/platform/school-payouts/payouts", { params: { query: { status: status || undefined, cursor, limit } } })));

export const fetchPlatformPayout = async (payoutId: string) => (unwrap(await api().GET("/api/v1/platform/school-payouts/payouts/{payoutId}", { params: { path: { payoutId } } }))) as Payout;

export const fetchPlatformPayoutLines = async (payoutId: string, cursor?: string, limit = 50) => page<Line>(unwrap(await api().GET("/api/v1/platform/school-payouts/payouts/{payoutId}/lines", { params: { path: { payoutId }, query: { cursor, limit } } })));

/** Prepares a payout; the caller passes one `Idempotency-Key` per press (kept while the same request is retried). */
export const createPayout = async (schoolId: string, idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/platform/school-payouts/payouts", {
      body: { schoolId },
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );

const act = (path: "approve" | "second-approve") => async (payoutId: string) =>
  path === "approve"
    ? unwrap(await api().POST("/api/v1/platform/school-payouts/payouts/{payoutId}/approve", { params: { path: { payoutId } } }))
    : unwrap(await api().POST("/api/v1/platform/school-payouts/payouts/{payoutId}/second-approve", { params: { path: { payoutId } } }));

export const approvePayout = act("approve");
export const secondApprovePayout = act("second-approve");

export const rejectPayout = async (payoutId: string, reasonCode: PayoutRejectReason) =>
  unwrap(await api().POST("/api/v1/platform/school-payouts/payouts/{payoutId}/reject", { params: { path: { payoutId } }, body: { reasonCode } }));

export const markPaid = async (payoutId: string, transferReference: string) =>
  unwrap(
    await api().POST("/api/v1/platform/school-payouts/payouts/{payoutId}/paid", { params: { path: { payoutId } }, body: { transferReference } }),
  );

export const markFailed = async (payoutId: string, reasonCode: PayoutFailReason) =>
  unwrap(await api().POST("/api/v1/platform/school-payouts/payouts/{payoutId}/failed", { params: { path: { payoutId } }, body: { reasonCode } }));
