import { describe, expect, it } from "vitest";
import { cashActions, closeForCashierRequest, closeRequest, openRequest, parseCashAmount } from "./cash";

describe("cash session requests", () => {
  it("accepts zero and refuses an empty or unreadable amount", () => {
    expect(parseCashAmount("0", "USD")).toEqual({ minor: 0, error: null });
    expect(parseCashAmount("1,250.50", "USD")).toEqual({ minor: 125_050, error: null });
    expect(parseCashAmount("  ", "USD")).toEqual({ minor: null, error: "required" });
    expect(parseCashAmount("-3", "USD")).toEqual({ minor: null, error: "amount" });
  });

  it("sends a campus and a reason only when chosen, and never a difference", () => {
    expect(openRequest(500, "")).toEqual({ openingFloatMinor: 500 });
    expect(openRequest(500, "c1")).toEqual({ openingFloatMinor: 500, campusId: "c1" });
    expect(closeRequest(700, "")).toEqual({ countedMinor: 700 });
    expect(closeRequest(700, "MISSING_CASH")).toEqual({ countedMinor: 700, differenceReasonCode: "MISSING_CASH" });
    expect(closeForCashierRequest(700, "", "CASHIER_LEFT")).toEqual({ countedMinor: 700, absenceReasonCode: "CASHIER_LEFT" });
  });
});

describe("cash session buttons", () => {
  const viewer = { userId: "me", canRecord: true, canVerify: true };

  it("lets only the cashier count, while open or sent back", () => {
    expect(cashActions({ status: "OPEN", cashierId: "me" }, viewer)).toEqual({ count: true, countForCashier: false, decide: false });
    expect(cashActions({ status: "REJECTED", cashierId: "me" }, viewer).count).toBe(true);
    expect(cashActions({ status: "OPEN", cashierId: "other" }, viewer).count).toBe(false);
    expect(cashActions({ status: "OPEN", cashierId: "me" }, { ...viewer, canRecord: false }).count).toBe(false);
  });

  it("lets a holder of verify count somebody else's session, never their own", () => {
    expect(cashActions({ status: "OPEN", cashierId: "other" }, viewer)).toEqual({ count: false, countForCashier: true, decide: false });
    expect(cashActions({ status: "REJECTED", cashierId: "other" }, viewer).countForCashier).toBe(true);
    expect(cashActions({ status: "OPEN", cashierId: "other" }, { ...viewer, canVerify: false }).countForCashier).toBe(false);
    expect(cashActions({ status: "CLOSED", cashierId: "other" }, viewer).countForCashier).toBe(false);
  });

  it("offers the decision on a waiting count to holders of verify; the two-person rule stays the API's", () => {
    expect(cashActions({ status: "CLOSED", cashierId: "me" }, viewer).decide).toBe(true);
    expect(cashActions({ status: "CLOSED", cashierId: "other" }, { ...viewer, canVerify: false }).decide).toBe(false);
    expect(cashActions({ status: "SIGNED_OFF", cashierId: "me" }, viewer)).toEqual({ count: false, countForCashier: false, decide: false });
  });
});
