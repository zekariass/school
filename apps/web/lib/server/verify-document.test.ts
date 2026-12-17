import { afterEach, describe, expect, it, vi } from "vitest";

import { readAnswer, verifyDocument } from "./verify-document";

const TOKEN = "abcdefghij_KLMNOPQR-12";
const from = { apiOrigin: "http://api.internal", locale: "am", headers: new Headers({ cookie: "session=1" }) };

afterEach(() => vi.unstubAllGlobals());

function answering(response: Response) {
  const fetch = vi.fn<(url: string, init: RequestInit) => Promise<Response>>().mockResolvedValue(response);
  vi.stubGlobal("fetch", fetch);
  return fetch;
}

describe("checking a printed document", () => {
  it("posts the token in the body, never in the URL, with no session and no cache", async () => {
    const fetch = answering(
      Response.json({ status: "VALID", documentType: "TRANSCRIPT", schoolName: "A School", issuedOn: "2026-07-01" }),
    );
    await expect(verifyDocument(TOKEN, from)).resolves.toEqual({
      kind: "answer",
      status: "VALID",
      documentType: "TRANSCRIPT",
      schoolName: "A School",
      issuedOn: "2026-07-01",
    });
    const [url, init] = fetch.mock.calls[0]!;
    expect(url).toBe("http://api.internal/api/v1/documents/verify");
    expect(init.method).toBe("POST");
    expect(init.cache).toBe("no-store");
    expect(JSON.parse(init.body as string)).toEqual({ token: TOKEN });
    const sent = new Headers(init.headers);
    expect(sent.get("accept-language")).toBe("am");
    expect(sent.get("authorization")).toBeNull();
    expect(sent.get("cookie")).toBeNull();
  });

  it("takes a fee receipt's number and amount, and nothing that is not one", () => {
    expect(
      readAnswer({ status: "VOIDED", documentType: "RECEIPT", receiptNumber: "RCT-2026-000001", amountMinor: 125000, currencyCode: "USD" }),
    ).toMatchObject({ status: "VOIDED", documentType: "RECEIPT", receiptNumber: "RCT-2026-000001", amountMinor: 125000, currencyCode: "USD" });
    const odd = readAnswer({ status: "VALID", amountMinor: "125000", currencyCode: "<b>" });
    expect(odd).toMatchObject({ status: "VALID" });
    expect(odd.kind === "answer" ? [odd.amountMinor, odd.currencyCode] : null).toEqual([undefined, undefined]);
  });

  it("answers a value that cannot be a token as unknown, without asking", async () => {
    const fetch = answering(Response.json({ status: "VALID" }));
    await expect(verifyDocument("short", from)).resolves.toEqual({ kind: "answer", status: "UNKNOWN" });
    expect(fetch).not.toHaveBeenCalled();
  });

  it("passes on the API's rate-limit words and Retry-After", async () => {
    answering(Response.json({ detail: "Too many checks." }, { status: 429, headers: { "retry-after": "42" } }));
    await expect(verifyDocument(TOKEN, from)).resolves.toEqual({ kind: "limited", message: "Too many checks.", retryAfter: 42 });
  });

  it("is unavailable, never an answer, when the API fails or says something else", async () => {
    answering(new Response("down", { status: 503 }));
    await expect(verifyDocument(TOKEN, from)).resolves.toEqual({ kind: "unavailable" });
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new Error("refused")));
    await expect(verifyDocument(TOKEN, from)).resolves.toEqual({ kind: "unavailable" });
    expect(readAnswer({ status: "MAYBE" })).toEqual({ kind: "unavailable" });
  });

  it("takes over only the fields of the public answer", () => {
    expect(readAnswer({ status: "REVOKED", studentName: "x", documentType: "OTHER" })).toEqual({
      kind: "answer",
      status: "REVOKED",
      documentType: undefined,
      schoolName: undefined,
      issuedOn: undefined,
    });
  });
});
