import { beforeEach, describe, expect, it, vi } from "vitest";

const calls: { method: string; path: string; params: unknown }[] = [];
const respond = (method: string) => async (path: string, init?: { params?: unknown }) => {
  calls.push({ method, path, params: init?.params });
  return { data: { items: [] }, response: { ok: true, status: 200 } };
};

vi.mock("@/lib/api-client", () => ({
  getBrowserApi: () => ({ GET: respond("GET"), POST: respond("POST"), PUT: respond("PUT"), PATCH: respond("PATCH") }),
}));

const { PLATFORM_BANK_SCOPE, isPlatformScope } = await import("./keys");
const queries = await import("./bank-queries");

beforeEach(() => {
  calls.length = 0;
});

describe("the bank calls of the platform console", () => {
  it("knows the platform scope from a school's id", () => {
    expect(isPlatformScope(PLATFORM_BANK_SCOPE)).toBe(true);
    expect(isPlatformScope("0198c2f0-1111-7000-8000-000000000002")).toBe(false);
  });

  it("asks the platform endpoints for the platform scope and the school's for a school", async () => {
    const school = "0198c2f0-1111-7000-8000-000000000002";
    await queries.fetchBanks(PLATFORM_BANK_SCOPE);
    await queries.fetchBank(PLATFORM_BANK_SCOPE, "b1");
    await queries.createBank(PLATFORM_BANK_SCOPE, { name: "x" }, "k");
    await queries.updateBank(PLATFORM_BANK_SCOPE, "b1", { name: "y" });
    await queries.fetchBankQuestions(PLATFORM_BANK_SCOPE, "b1", {});
    await queries.fetchBankQuestion(PLATFORM_BANK_SCOPE, "b1", "q1");
    await queries.addBankQuestion(PLATFORM_BANK_SCOPE, "b1", {} as never, "k");
    await queries.changeBankQuestion(PLATFORM_BANK_SCOPE, "b1", "q1", {} as never, 1);
    await queries.approveQuestions(PLATFORM_BANK_SCOPE, "b1", []);
    await queries.retireQuestion(PLATFORM_BANK_SCOPE, "b1", "q1");
    await queries.importQuestions(PLATFORM_BANK_SCOPE, "b1", "csv", "k");
    expect(calls).toHaveLength(11);
    for (const call of calls) expect(call.path, `${call.method} ${call.path}`).toMatch(/^\/api\/v1\/platform\/question-banks/);

    calls.length = 0;
    await queries.fetchBanks(school);
    await queries.fetchBank(school, "b1");
    await queries.approveQuestions(school, "b1", []);
    for (const call of calls) expect(call.path).toMatch(/^\/api\/v1\/schools\/\{schoolId\}\/question-banks/);
  });

  it("sends the id of a school only in a school's path", async () => {
    await queries.fetchBank(PLATFORM_BANK_SCOPE, "b1");
    expect(JSON.stringify(calls[0]?.params)).not.toContain("schoolId");
  });
});
