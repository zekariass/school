import { describe, expect, it } from "vitest";
import { ApiRequestError } from "@/lib/api-error";
import { blockOf, canChoose, canTry, endOf, invoiceKind, isBillingOff, modeOf, percentOf, rangeOf, stateOf, type BillingView, type PlanQuote } from "./billing";

const view = (over: Partial<BillingView> = {}): BillingView =>
  ({
    state: "NONE",
    studentCount: 120,
    trialAvailable: true,
    trialDays: 90,
    graceDays: 30,
    invoiceValidDays: 30,
    canIssueInvoice: true,
    timeZone: "UTC",
    ...over,
  }) as BillingView;

const quote = (over: Partial<PlanQuote> = {}): PlanQuote =>
  ({
    planCode: "PLAN_A",
    planName: "Plan A",
    billingPeriod: "YEARLY",
    currencyCode: "XXX",
    pricingMode: "BAND",
    studentCount: 120,
    listAmountMinor: 1000,
    sizeDiscountMinor: 50,
    schoolDiscountBasisPoints: 0,
    schoolDiscountMinor: 0,
    amountMinor: 950,
    fits: true,
    current: false,
    lines: [],
    ...over,
  }) as PlanQuote;

describe("school billing: what the answer says", () => {
  it("never reads an unknown state as a paid one", () => {
    expect(stateOf(view({ state: "ACTIVE" }))).toBe("ACTIVE");
    expect(stateOf(view({ state: "SOMETHING_NEW" as BillingView["state"] }))).toBe("NONE");
    expect(blockOf(view({ blocked: "PAID_AHEAD" }))).toBe("PAID_AHEAD");
    expect(blockOf(view({ blocked: "NEW_REASON" as BillingView["blocked"] }))).toBeNull();
    expect(modeOf("PER_STUDENT")).toBe("PER_STUDENT");
    expect(modeOf("OTHER")).toBeNull();
  });

  it("shows the date that matters in each state, as the API sent it", () => {
    expect(endOf(view({ state: "TRIALING", trialEndsAt: "2027-01-01T00:00:00Z", periodEnd: "2027-01-02T00:00:00Z" }))).toBe("2027-01-01T00:00:00Z");
    expect(endOf(view({ state: "ACTIVE", periodEnd: "2027-01-02T00:00:00Z" }))).toBe("2027-01-02T00:00:00Z");
    expect(endOf(view({ state: "GRACE", periodEnd: "2027-01-02T00:00:00Z", graceEndsAt: "2027-02-01T00:00:00Z" }))).toBe("2027-02-01T00:00:00Z");
    expect(endOf(view({ state: "EXPIRED", periodEnd: "2027-01-02T00:00:00Z" }))).toBeUndefined();
  });

  it("offers a plan only when the API lets the school ask for an invoice, the plan fits and there is something to pay", () => {
    expect(canChoose(quote(), view())).toBe(true);
    expect(canChoose(quote({ fits: false }), view())).toBe(false);
    expect(canChoose(quote({ amountMinor: 0 }), view())).toBe(false);
    expect(canChoose(quote(), view({ canIssueInvoice: false, blocked: "MANAGED_BY_PLATFORM" }))).toBe(false);
    expect(canTry(quote(), view())).toBe(true);
    expect(canTry(quote(), view({ trialAvailable: false }))).toBe(false);
    expect(canTry(quote(), view({ state: "EXPIRED" }))).toBe(false);
    expect(canTry(quote({ fits: false }), view())).toBe(false);
  });

  it("reads invoices and percentages exactly", () => {
    expect(invoiceKind({ status: "PAID" })).toBe("paid");
    expect(invoiceKind({ status: "ISSUED" })).toBe("open");
    expect(invoiceKind({ status: "VOID", voidReasonCode: "EXPIRED" })).toBe("expired");
    expect(invoiceKind({ status: "VOID", voidReasonCode: "REPLACED" })).toBe("void");
    expect(percentOf(1500)).toBe("15");
    expect(percentOf(1250)).toBe("12.5");
    expect(percentOf(1505)).toBe("15.05");
    expect(percentOf(10_000)).toBe("100");
    expect(rangeOf({ minStudents: 0, maxStudents: 100 })).toBe("0–100");
    expect(rangeOf({ minStudents: 501 })).toBe("501+");
  });

  it("knows the API's 'switched off' answer from any other refusal", () => {
    const off = new ApiRequestError(403, { code: "school_billing.disabled", title: "x", status: 403 } as never);
    const denied = new ApiRequestError(403, { code: "forbidden", title: "x", status: 403 } as never);
    expect(isBillingOff(off)).toBe(true);
    expect(isBillingOff(denied)).toBe(false);
    expect(isBillingOff(new Error("x"))).toBe(false);
  });
});
