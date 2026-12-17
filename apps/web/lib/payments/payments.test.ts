import { afterEach, describe, expect, it, vi } from "vitest";
import { afterStart, outcomeOf, safeCheckoutUrl } from "./checkout";
import { forgetPayment, parseRemembered, readRememberedRaw, rememberPayment, RETURN_MEMORY_KEY } from "./return-memory";
import { isPaymentReturnPath } from "./return-path";

const PAYMENT = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
const INVOICE = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f02";

describe("the only address the browser is sent to", () => {
  it("is an https address", () => {
    expect(safeCheckoutUrl("https://checkout.example.test/pay/abc?x=1")).toBe("https://checkout.example.test/pay/abc?x=1");
  });

  it.each([
    undefined,
    null,
    "",
    "http://checkout.example.test/pay",
    "javascript:alert(1)",
    "data:text/html,x",
    "/pay/abc",
    "//checkout.example.test/pay",
    "https://user:secret@checkout.example.test/pay",
  ])("is never %s", (value) => {
    expect(safeCheckoutUrl(value)).toBeNull();
  });
});

describe("what a payment is", () => {
  it("succeeded only when the server says SUCCEEDED and nothing needs a person", () => {
    expect(outcomeOf({ status: "SUCCEEDED", needsReview: false })).toBe("succeeded");
    expect(outcomeOf({ status: "SUCCEEDED", needsReview: true })).toBe("review");
    expect(outcomeOf({ status: "PENDING", needsReview: true })).toBe("review");
    expect(outcomeOf({ status: "PENDING", needsReview: false })).toBe("pending");
    expect(outcomeOf({ status: "INITIATED", needsReview: false })).toBe("pending");
    expect(outcomeOf({ status: "FAILED", needsReview: false })).toBe("failed");
    expect(outcomeOf({ status: "CANCELLED", needsReview: false })).toBe("cancelled");
    expect(outcomeOf({ status: "REVERSED", needsReview: false })).toBe("reversed");
    // A status this screen does not know is never success.
    expect(outcomeOf({ status: "SOMETHING_NEW", needsReview: false })).toBe("pending");
  });

  it("redirects only an open payment with a usable link", () => {
    const open = { status: "PENDING", needsReview: false, checkoutUrl: "https://checkout.example.test/p" };
    expect(afterStart(open)).toEqual({ kind: "redirect", url: "https://checkout.example.test/p" });
    expect(afterStart({ ...open, checkoutUrl: "http://checkout.example.test/p" })).toEqual({ kind: "unsafe" });
    expect(afterStart({ ...open, checkoutUrl: undefined })).toEqual({ kind: "check", outcome: "pending" });
    expect(afterStart({ ...open, needsReview: true })).toEqual({ kind: "check", outcome: "review" });
    expect(afterStart({ ...open, status: "SUCCEEDED" })).toEqual({ kind: "check", outcome: "succeeded" });
  });
});

describe("what the tab remembers across checkout", () => {
  const store = new Map<string, string>();
  const storage = {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => void store.set(key, value),
    removeItem: (key: string) => void store.delete(key),
  };

  afterEach(() => {
    store.clear();
    vi.unstubAllGlobals();
  });

  it("is two ids and nothing else", () => {
    vi.stubGlobal("window", { sessionStorage: storage });
    rememberPayment({ paymentId: PAYMENT, invoiceId: INVOICE });
    expect([...store.entries()]).toEqual([[RETURN_MEMORY_KEY, `${PAYMENT}|${INVOICE}`]]);
    expect(parseRemembered(readRememberedRaw())).toEqual({ paymentId: PAYMENT, invoiceId: INVOICE, kind: "fees" });
    forgetPayment();
    expect(store.size).toBe(0);
  });

  it("is the same two ids and the word tutor for a tutor's listing invoice", () => {
    vi.stubGlobal("window", { sessionStorage: storage });
    rememberPayment({ paymentId: PAYMENT, invoiceId: INVOICE, kind: "tutor" });
    expect([...store.entries()]).toEqual([[RETURN_MEMORY_KEY, `${PAYMENT}|${INVOICE}|tutor`]]);
    expect(parseRemembered(readRememberedRaw())).toEqual({ paymentId: PAYMENT, invoiceId: INVOICE, kind: "tutor" });
  });

  it("stores nothing that is not an id", () => {
    vi.stubGlobal("window", { sessionStorage: storage });
    rememberPayment({ paymentId: "Abebe Kebede 1250.00", invoiceId: INVOICE });
    expect(store.size).toBe(0);
  });

  it("copes with storage that refuses", () => {
    vi.stubGlobal("window", {
      sessionStorage: {
        getItem: () => {
          throw new Error("denied");
        },
        setItem: () => {
          throw new Error("denied");
        },
        removeItem: () => {
          throw new Error("denied");
        },
      },
    });
    expect(() => rememberPayment({ paymentId: PAYMENT, invoiceId: INVOICE })).not.toThrow();
    expect(readRememberedRaw()).toBeNull();
    expect(() => forgetPayment()).not.toThrow();
  });

  it.each([null, "", "x|y", PAYMENT, `${PAYMENT}|${INVOICE}|more`, `${PAYMENT}|${INVOICE}|tutor|more`, `${PAYMENT}|${INVOICE}|`])("reads nothing from %s", (raw) => {
    expect(parseRemembered(raw)).toBeNull();
  });
});

describe("the return address the proxy cleans", () => {
  it.each(["/payments/return", "/en/payments/return", "/am/payments/return/"])("matches %s", (path) => {
    expect(isPaymentReturnPath(path)).toBe(true);
  });

  it.each(["/en/payments", "/en/payments/return/extra", "/en/family/fees", "/en/s/demo/fees/payments"])("leaves %s alone", (path) => {
    expect(isPaymentReturnPath(path)).toBe(false);
  });
});
