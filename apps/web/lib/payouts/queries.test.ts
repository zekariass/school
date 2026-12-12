import { beforeEach, describe, expect, it, vi } from "vitest";

interface Call {
  method: string;
  path: string;
  init: { body?: unknown; headers?: Record<string, string>; params?: unknown } | undefined;
}
const calls: Call[] = [];
const ok = { data: {}, response: { ok: true, status: 200, headers: new Headers() } };
vi.mock("@/lib/api-client", () => ({
  getBrowserApi: () => {
    const make = (method: string) => async (path: string, init?: Call["init"]) => {
      calls.push({ method, path, init });
      return ok;
    };
    return { GET: make("GET"), POST: make("POST"), DELETE: make("DELETE") };
  },
}));

import { addPayoutAccount, fetchPayoutAccounts, fetchPayoutMethods, fetchPayoutTerms, fetchPayouts, removePayoutAccount, requestPayout, withdrawPayout } from "./queries";

beforeEach(() => {
  calls.length = 0;
});

describe("the payout calls", () => {
  it("reads the methods, accounts, terms and requests of the tutor's own wallet", async () => {
    await fetchPayoutMethods();
    await fetchPayoutAccounts();
    await fetchPayoutTerms();
    await fetchPayouts("c1");
    expect(calls.map((c) => `${c.method} ${c.path}`)).toEqual([
      "GET /api/v1/tutoring/wallet/payout-methods",
      "GET /api/v1/tutoring/wallet/payout-accounts",
      "GET /api/v1/tutoring/wallet/payout-terms",
      "GET /api/v1/tutoring/wallet/payouts",
    ]);
    expect(calls[3]?.init?.params).toEqual({ query: { cursor: "c1", limit: 20 } });
  });

  it("adds an account without an Idempotency-Key (the number would be hashed into the idempotency store)", async () => {
    await addPayoutAccount({ methodCode: "M", holderName: "A B", accountNumber: "1234567890" });
    expect(calls[0]).toMatchObject({ method: "POST", path: "/api/v1/tutoring/wallet/payout-accounts" });
    expect(calls[0]?.init?.headers).toBeUndefined();
  });

  it("asks for a payout with the caller's Idempotency-Key", async () => {
    await requestPayout({ accountId: "a", amountMinor: 100000, currencyCode: "KES" }, "key-1");
    expect(calls[0]).toMatchObject({ method: "POST", path: "/api/v1/tutoring/wallet/payouts" });
    expect(calls[0]?.init?.headers).toEqual({ "Idempotency-Key": "key-1" });
  });

  it("withdraws one request by its id, with no body and no key", async () => {
    await withdrawPayout("p-1");
    expect(calls[0]).toMatchObject({ method: "POST", path: "/api/v1/tutoring/wallet/payouts/{payoutId}/withdraw" });
    expect(calls[0]?.init?.params).toEqual({ path: { payoutId: "p-1" } });
    expect(calls[0]?.init?.body).toBeUndefined();
    expect(calls[0]?.init?.headers).toBeUndefined();
  });

  it("removes an account by its id", async () => {
    await removePayoutAccount("a-1");
    expect(calls[0]).toMatchObject({ method: "DELETE", path: "/api/v1/tutoring/wallet/payout-accounts/{accountId}" });
    expect(calls[0]?.init?.params).toEqual({ path: { accountId: "a-1" } });
  });
});
