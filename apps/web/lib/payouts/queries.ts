/**
 * The calls of the tutor's payout screens (M49w): where the money goes (accounts), what may be asked for (the terms), the
 * requests. Money amounts, bank names and masked numbers live in TanStack memory briefly (`PAYOUT_GC_MS`) under keys that hold a
 * cursor and nothing else. **The typed account number is never a query**: `addPayoutAccount` is called only from a mutation with
 * `gcTime: 0` that is reset after every outcome (`lib/payouts/send.ts`, `components/payouts/account-dialog.tsx`).
 */
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import type { PayoutAccountCreate, PayoutCreate } from "./types";

/** Payout screens stay in memory for three minutes after the tutor leaves them. */
export const PAYOUT_GC_MS = 3 * 60_000;
export const PAYOUT_PAGE = 20;

export const pyk = {
  root: ["payouts"] as const,
  methods: ["payouts", "methods"] as const,
  accounts: ["payouts", "accounts"] as const,
  terms: ["payouts", "terms"] as const,
  requests: ["payouts", "requests"] as const,
};

const api = () => getBrowserApi();

export const fetchPayoutMethods = async () => unwrap(await api().GET("/api/v1/tutoring/wallet/payout-methods"));

export const fetchPayoutAccounts = async () => unwrap(await api().GET("/api/v1/tutoring/wallet/payout-accounts"));

export const fetchPayoutTerms = async () => unwrap(await api().GET("/api/v1/tutoring/wallet/payout-terms"));

/** Not idempotent on purpose (the number would be hashed into the idempotency store): no `Idempotency-Key`. */
export async function addPayoutAccount(body: PayoutAccountCreate) {
  return unwrap(await api().POST("/api/v1/tutoring/wallet/payout-accounts", { body }));
}

export async function removePayoutAccount(accountId: string) {
  ensureOk(await api().DELETE("/api/v1/tutoring/wallet/payout-accounts/{accountId}", { params: { path: { accountId } } }));
}

export async function fetchPayouts(cursor: string | undefined) {
  return unwrap(await api().GET("/api/v1/tutoring/wallet/payouts", { params: { query: { cursor, limit: PAYOUT_PAGE } } }));
}

/** Idempotent: the caller keeps one key while the same request is retried after a lost answer. */
export async function requestPayout(body: PayoutCreate, idempotencyKey: string) {
  return unwrap(await api().POST("/api/v1/tutoring/wallet/payouts", { body, headers: { "Idempotency-Key": idempotencyKey } }));
}

export async function withdrawPayout(payoutId: string) {
  return unwrap(await api().POST("/api/v1/tutoring/wallet/payouts/{payoutId}/withdraw", { params: { path: { payoutId } } }));
}
