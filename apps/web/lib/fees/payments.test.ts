import { describe, expect, it } from "vitest";
import { buildRecordRequest, emptyRecordForm, invoiceTakesPayment, manualPaymentActions } from "./payments";

const context = { studentId: "st-1", currency: "USD", today: "2026-12-03" };
const form = (patch: Partial<ReturnType<typeof emptyRecordForm>> = {}) => ({ ...emptyRecordForm(context.today), amount: "1,250.50", ...patch });

describe("buildRecordRequest", () => {
  it("turns what was typed into minor units and never sends a currency", () => {
    const { request, errors } = buildRecordRequest(form(), context);
    expect(errors).toBeNull();
    expect(request).toEqual({ studentId: "st-1", method: "CASH", amountMinor: 125_050, receivedOn: "2026-12-03", allowCredit: false });
    expect(request).not.toHaveProperty("currencyCode");
  });

  it("names the invoice and a slip number only when there is one", () => {
    const { request } = buildRecordRequest(form({ invoiceId: "inv-1", method: "CHEQUE", reference: "  CHQ-7 ", allowCredit: true }), context);
    expect(request).toMatchObject({ invoiceId: "inv-1", method: "CHEQUE", reference: "CHQ-7", allowCredit: true });
    // A number typed before switching to cash is not sent.
    expect(buildRecordRequest(form({ method: "CASH", reference: "CHQ-7" }), context).request).not.toHaveProperty("reference");
  });

  it("refuses an empty, zero or unreadable amount, a future date and a long reference", () => {
    expect(buildRecordRequest(form({ amount: " " }), context).errors).toEqual({ amount: "required" });
    expect(buildRecordRequest(form({ amount: "0" }), context).errors).toEqual({ amount: "amount" });
    expect(buildRecordRequest(form({ amount: "12,3456" }), context).errors).toEqual({ amount: "amount" });
    expect(buildRecordRequest(form({ amount: "-5" }), context).errors).toEqual({ amount: "amount" });
    expect(buildRecordRequest(form({ receivedOn: "2026-12-04" }), context).errors).toEqual({ receivedOn: "future" });
    expect(buildRecordRequest(form({ receivedOn: "" }), context).errors).toEqual({ receivedOn: "date" });
    expect(buildRecordRequest(form({ method: "BANK_DEPOSIT_SLIP", reference: "x".repeat(61) }), context).errors).toEqual({ reference: "tooLong" });
  });

  it("does not judge the amount against what is owed: the API does", () => {
    expect(buildRecordRequest(form({ amount: "999999999" }), context).errors).toBeNull();
  });
});

describe("the buttons a record's state offers", () => {
  it("verifies or rejects a waiting payment and voids a verified one", () => {
    expect(manualPaymentActions("PENDING")).toEqual(["verify", "reject"]);
    expect(manualPaymentActions("VERIFIED")).toEqual(["void"]);
    expect(manualPaymentActions("REJECTED")).toEqual([]);
    expect(manualPaymentActions("VOIDED")).toEqual([]);
  });

  it("takes money only on an invoice that still asks for it", () => {
    expect((["ISSUED", "PARTIALLY_PAID", "OVERDUE"] as const).every(invoiceTakesPayment)).toBe(true);
    expect((["PAID", "VOID", "CANCELLED"] as const).some(invoiceTakesPayment)).toBe(false);
  });
});
