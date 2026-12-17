import { describe, expect, it } from "vitest";
import { applicationActions, buildReturnRequest, buildUseRequest, emptyReturnForm, freeBalances, returnActions } from "./credit";

const context = { studentId: "st-1", currency: "USD", today: "2026-12-08" };

describe("the request to use credit", () => {
  it("carries the ids and the typed amount in minor units", () => {
    expect(buildUseRequest({ invoiceId: "inv-1", amount: "12.50" }, context).request).toEqual({ studentId: "st-1", invoiceId: "inv-1", amountMinor: 1_250 });
  });

  it("needs an invoice and an amount above zero", () => {
    expect(buildUseRequest({ invoiceId: "", amount: "1" }, context).errors).toEqual({ invoiceId: "invoice" });
    expect(buildUseRequest({ invoiceId: "inv-1", amount: " " }, context).errors).toEqual({ amount: "required" });
    expect(buildUseRequest({ invoiceId: "inv-1", amount: "0" }, context).errors).toEqual({ amount: "amount" });
  });
});

describe("the record of a return", () => {
  const form = { ...emptyReturnForm(context.today), amount: "30", reference: " TX-9 " };

  it("sends the reference trimmed and no currency", () => {
    expect(buildReturnRequest(form, context).request).toEqual({
      studentId: "st-1",
      method: "MOBILE_MONEY",
      amountMinor: 3_000,
      returnedOn: "2026-12-08",
      reference: "TX-9",
    });
  });

  it("needs a reference unless the money went back in cash", () => {
    expect(buildReturnRequest({ ...form, reference: "" }, context).errors).toEqual({ reference: "required" });
    expect(buildReturnRequest({ ...form, method: "CASH", reference: "" }, context).request).not.toHaveProperty("reference");
  });

  it("refuses a day in the future", () => {
    expect(buildReturnRequest({ ...form, returnedOn: "2026-12-09" }, context).errors).toEqual({ returnedOn: "future" });
  });
});

describe("what a record's state offers", () => {
  it("follows the status", () => {
    expect(applicationActions("PENDING")).toEqual(["approve", "reject"]);
    expect(applicationActions("APPLIED")).toEqual(["void"]);
    expect(applicationActions("VOIDED")).toEqual([]);
    expect(returnActions("PENDING")).toEqual(["verify", "reject"]);
    expect(returnActions("VERIFIED")).toEqual(["void"]);
    expect(returnActions("REJECTED")).toEqual([]);
  });

  it("offers a request only out of what the API says is free", () => {
    expect(freeBalances([{ currencyCode: "USD", balanceMinor: 100, availableMinor: 0 }])).toEqual([]);
    expect(freeBalances([{ currencyCode: "USD", balanceMinor: 100 }])).toHaveLength(1);
  });
});
