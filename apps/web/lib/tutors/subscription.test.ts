import { describe, expect, it } from "vitest";
import {
  actionsOf,
  billingPeriodOf,
  blockedOf,
  endOf,
  headlineOf,
  invoiceKind,
  invoicePath,
  invoiceTone,
  noteOf,
  promotionOf,
  stateOf,
  voidReasonOf,
  type ListingSubscription,
  type PlatformInvoice,
} from "./subscription";

const INVOICE_ID = "7b2e1d63-2222-4333-8444-555566667777";

const invoice = (over: Partial<PlatformInvoice> = {}): PlatformInvoice => ({
  id: INVOICE_ID,
  invoiceNo: "PI-2026-000001",
  status: "ISSUED",
  subscriberType: "TUTOR",
  planCode: "TUTOR_PRO",
  billingPeriod: "MONTHLY",
  countryCode: "KE",
  currencyCode: "KES",
  amountMinor: 150000,
  dueDate: "2026-12-23",
  issuedAt: "2026-12-09T08:00:00Z",
  periodStart: "2026-12-09",
  periodEnd: "2027-01-08",
  ...over,
});

const sub = (over: Partial<ListingSubscription> = {}): ListingSubscription => ({ state: "NONE", visible: false, canSubscribe: true, trialAvailable: true, trialDays: 14, ...over });

describe("the state the screen explains", () => {
  it.each([
    [{ state: "NONE" }, "NONE_TRIAL"],
    [{ state: "NONE", trialAvailable: false }, "NONE_PAY"],
    [{ state: "NONE", canSubscribe: false, blocked: "NOT_VERIFIED" }, "NONE_NOT_VERIFIED"],
    [{ state: "NONE", canSubscribe: false, blocked: "SUSPENDED" }, "NONE_SUSPENDED"],
    [{ state: "NONE", canSubscribe: false, blocked: "LISTING_NOT_APPROVED" }, "NONE_LISTING_NOT_APPROVED"],
    [{ state: "NONE", canSubscribe: false, blocked: "NO_PRICE" }, "NONE_NO_PRICE"],
    [{ state: "NONE", canSubscribe: false, trialAvailable: false, blocked: "LISTING_FREE" }, "NONE_LISTING_FREE"],
    [{ state: "TRIALING" }, "TRIALING"],
    [{ state: "ACTIVE" }, "ACTIVE"],
    [{ state: "GRACE" }, "GRACE"],
    [{ state: "EXPIRED" }, "EXPIRED"],
    // The state decides once there is a run; a block is a second line, not the headline.
    [{ state: "ACTIVE", canSubscribe: false, blocked: "SUSPENDED" }, "ACTIVE"],
  ] as const)("%j reads as %s", (over, headline) => {
    expect(headlineOf(sub(over))).toBe(headline);
  });

  it("tells a listing that is with a reviewer from one that was never sent, from the profile's own status", () => {
    const blocked = sub({ canSubscribe: false, trialAvailable: false, blocked: "LISTING_NOT_APPROVED" });
    expect(headlineOf(blocked, "PENDING_REVIEW")).toBe("NONE_IN_REVIEW");
    expect(headlineOf(blocked, "DRAFT")).toBe("NONE_LISTING_NOT_APPROVED");
    expect(headlineOf(blocked)).toBe("NONE_LISTING_NOT_APPROVED");
    expect(noteOf({ ...blocked, state: "EXPIRED" }, "PENDING_REVIEW")).toBe("IN_REVIEW");
    expect(noteOf({ ...blocked, state: "EXPIRED" }, "DRAFT")).toBe("LISTING_NOT_APPROVED");
  });

  it("treats a state or reason this app does not know as nothing, never as a paid period", () => {
    expect(stateOf({ state: "SOMETHING_NEW" as never })).toBe("NONE");
    expect(blockedOf({ blocked: "SOMETHING_NEW" as never })).toBeNull();
    expect(headlineOf(sub({ state: "SOMETHING_NEW" as never, trialAvailable: false }))).toBe("NONE_PAY");
  });

  it("gives the second line only once there is a run, and paid ahead as such", () => {
    expect(noteOf(sub({ state: "NONE", canSubscribe: false, blocked: "NOT_VERIFIED" }))).toBeNull();
    expect(noteOf(sub({ state: "ACTIVE", canSubscribe: false, blocked: "PAID_AHEAD" }))).toBe("PAID_AHEAD");
    expect(noteOf(sub({ state: "GRACE", blocked: "NO_PRICE", canSubscribe: false }))).toBe("NO_PRICE");
    expect(noteOf(sub({ state: "ACTIVE", blocked: "LISTING_FREE", canSubscribe: false }))).toBe("LISTING_FREE");
  });

  it("shows the date of the state as the API sent it, and none for the states without one", () => {
    const dates = { trialEndsAt: "2026-12-23T00:00:00Z", periodEnd: "2027-01-09T00:00:00Z", graceEndsAt: "2027-01-16T00:00:00Z" };
    expect(endOf(sub({ state: "TRIALING", ...dates }))).toBe(dates.trialEndsAt);
    expect(endOf(sub({ state: "ACTIVE", ...dates }))).toBe(dates.periodEnd);
    expect(endOf(sub({ state: "GRACE", ...dates }))).toBe(dates.graceEndsAt);
    expect(endOf(sub({ state: "EXPIRED", ...dates }))).toBeUndefined();
    expect(endOf(sub({ state: "NONE", ...dates }))).toBeUndefined();
  });
});

describe("the buttons come from the API's flags", () => {
  it("offers the trial and subscribing together when both are allowed", () => {
    expect(actionsOf(sub()).map((a) => a.kind)).toEqual(["trial", "subscribe"]);
  });

  it("offers nothing when the API says the tutor cannot subscribe", () => {
    expect(actionsOf(sub({ canSubscribe: false, blocked: "NOT_VERIFIED" }))).toEqual([]);
    // A trial that is available but not allowed is not offered either.
    expect(actionsOf(sub({ canSubscribe: false, trialAvailable: true }))).toEqual([]);
  });

  it("offers no trial once it is used", () => {
    expect(actionsOf(sub({ state: "EXPIRED", trialAvailable: false })).map((a) => a.kind)).toEqual(["subscribe"]);
  });

  it("offers paying the open invoice instead of asking for another", () => {
    const open = invoice();
    expect(actionsOf(sub({ state: "TRIALING", trialAvailable: false, openInvoice: open }))).toEqual([{ kind: "pay", invoice: open }]);
  });

  it("does not offer to pay an invoice that is not open", () => {
    expect(actionsOf(sub({ state: "ACTIVE", trialAvailable: false, canSubscribe: false, openInvoice: invoice({ status: "PAID" }) }))).toEqual([]);
  });
});

describe("price and promotion are shown only as the API sends them", () => {
  it("knows the billing periods it has words for, and no others", () => {
    expect(billingPeriodOf("MONTHLY")).toBe("MONTHLY");
    expect(billingPeriodOf("YEARLY")).toBe("YEARLY");
    expect(billingPeriodOf("HALF_YEARLY")).toBe("HALF_YEARLY");
    expect(billingPeriodOf("QUARTERLY")).toBeNull();
    expect(billingPeriodOf(undefined)).toBeNull();
  });

  it("shows a promotion only when it is marked and the usual price is there", () => {
    const price = { planCode: "TUTOR_PRO", billingPeriod: "MONTHLY", currencyCode: "KES", amountMinor: 100000 };
    expect(promotionOf({ ...price, promotional: true, standardAmountMinor: 150000 })).toEqual({ standardMinor: 150000 });
    expect(promotionOf({ ...price, promotional: false, standardAmountMinor: 150000 })).toBeNull();
    expect(promotionOf({ ...price, promotional: true })).toBeNull();
  });
});

describe("invoices", () => {
  it.each([
    [{ status: "ISSUED" }, "open"],
    [{ status: "OVERDUE" }, "open"],
    [{ status: "PAID" }, "paid"],
    [{ status: "VOID", voidReasonCode: "EXPIRED" }, "expired"],
    [{ status: "VOID", voidReasonCode: "REFUNDED" }, "void"],
    [{ status: "VOID" }, "void"],
    [{ status: "SOMETHING_NEW" }, "void"],
  ] as const)("%j is %s", (over, kind) => {
    expect(invoiceKind(over)).toBe(kind);
  });

  it("only an open invoice asks for attention, only a paid one is good news", () => {
    expect(invoiceTone("open")).toBe("warn");
    expect(invoiceTone("paid")).toBe("good");
    expect(invoiceTone("expired")).toBe("neutral");
    expect(invoiceTone("void")).toBe("neutral");
  });

  it("gives a voided invoice's reason only when it is one of the API's codes", () => {
    expect(voidReasonOf({ voidReasonCode: "REFUNDED" })).toBe("REFUNDED");
    expect(voidReasonOf({ voidReasonCode: "EXPIRED" })).toBeNull();
    expect(voidReasonOf({ voidReasonCode: "free text of someone" })).toBeNull();
  });

  it("puts the id and nothing else in an address", () => {
    expect(invoicePath(INVOICE_ID)).toBe(`/tutor/invoices/${INVOICE_ID}`);
  });
});
