import { MutationObserver, QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { oneShotOptions, sendThrough } from "./send";

/** The account number is a canary: it must never be found in the client's caches once the form has sent it and reset. */
const NUMBER = "ZZCANARY9988776655";
const HOLDER = "Canary Holder";

describe("sending an account", () => {
  const run = async (send: (body: { accountNumber: string; holderName: string }) => Promise<unknown>) => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, oneShotOptions(send));
    // As the dialog does: the mutation's `mutate` and `reset`, with the typed number as its variable.
    const result = await sendThrough({ run: (value) => observer.mutate(value), reset: () => observer.reset() }, { accountNumber: NUMBER, holderName: HOLDER });
    await new Promise((resolve) => setTimeout(resolve, 5));
    return { client, result };
  };
  const nothingKept = (client: QueryClient) => {
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(client.getQueryCache().getAll()).toEqual([]);
    expect(JSON.stringify(client.getMutationCache().getAll())).not.toContain("CANARY");
  };

  it("leaves no number in the mutation cache after a success", async () => {
    const sent: string[] = [];
    const { client, result } = await run(async (body) => {
      sent.push(body.accountNumber);
      return { id: "a1", accountMasked: "****6655" };
    });
    expect(result).toEqual({ ok: true, data: { id: "a1", accountMasked: "****6655" } });
    expect(sent).toEqual([NUMBER]);
    nothingKept(client);
  });

  it("leaves no number and no error in the mutation cache after a refusal, and hands the error back to the form", async () => {
    const refusal = new ApiRequestError(409, { type: "about:blank", title: "x", detail: "This account was added already.", status: 409 } as never);
    const { client, result } = await run(async () => {
      throw refusal;
    });
    expect(result).toEqual({ ok: false, error: refusal });
    nothingKept(client);
  });

  it("leaves nothing after a network failure either", async () => {
    const { client, result } = await run(async () => {
      throw new TypeError("network down");
    });
    expect(result.ok).toBe(false);
    nothingKept(client);
  });

  it("holds the number in the mutation cache only while the call runs, and never retries it", async () => {
    const client = new QueryClient();
    let release: () => void = () => undefined;
    let calls = 0;
    const observer = new MutationObserver(client, oneShotOptions(() => new Promise((resolve) => { calls += 1; release = () => resolve(undefined); })));
    const sending = sendThrough({ run: (value: string) => observer.mutate(value), reset: () => observer.reset() }, NUMBER);
    await new Promise((resolve) => setTimeout(resolve, 5));
    // while the call runs, the variable is there (that is what the reset after it is for)
    expect(JSON.stringify(client.getMutationCache().getAll().map((m) => m.state.variables))).toContain("CANARY");
    release();
    await sending;
    await new Promise((resolve) => setTimeout(resolve, 5));
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(calls).toBe(1);
  });

  it("is a mutation that is dropped at once and never retried", () => {
    const options = oneShotOptions(async () => undefined);
    expect(options.gcTime).toBe(0);
    expect(options.retry).toBe(false);
  });
});
