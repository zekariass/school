import { describe, expect, it } from "vitest";
import {
  effectsByOwner,
  isKnownEffect,
  mayOfferReversal,
  ownerOf,
  payableKey,
  referenceProblem,
  resolveCodesFor,
} from "./core";

describe("resolveCodesFor", () => {
  it("offers RETURNED_TO_PAYER only for a mismatch of a payment held for review", () => {
    expect(resolveCodesFor("AMOUNT_MISMATCH", "MISMATCH")).toContain("RETURNED_TO_PAYER");
    expect(resolveCodesFor("CURRENCY_MISMATCH", "MISMATCH")).toContain("RETURNED_TO_PAYER");
    expect(resolveCodesFor("AMOUNT_MISMATCH", "VERIFIED")).not.toContain("RETURNED_TO_PAYER");
    expect(resolveCodesFor("UNKNOWN_AT_PROVIDER", "MISMATCH")).not.toContain("RETURNED_TO_PAYER");
    expect(resolveCodesFor("STATUS_MISMATCH", undefined)).toEqual(["PROVIDER_CORRECTED", "RECORDED_ELSEWHERE", "OTHER"]);
  });
});

describe("mayOfferReversal", () => {
  it("offers it only for a verified success", () => {
    expect(mayOfferReversal({ status: "SUCCEEDED", verificationStatus: "VERIFIED" })).toBe(true);
    expect(mayOfferReversal({ status: "REVERSED", verificationStatus: "VERIFIED" })).toBe(false);
    expect(mayOfferReversal({ status: "PENDING", verificationStatus: "MISMATCH" })).toBe(false);
    expect(mayOfferReversal(undefined)).toBe(false);
  });
});

describe("referenceProblem", () => {
  it("follows the API's rule", () => {
    expect(referenceProblem("  ")).toBe("required");
    expect(referenceProblem(" CB-2026/42 ")).toBeNull();
    expect(referenceProblem("<script>")).toBe("invalid");
    expect(referenceProblem("x".repeat(101))).toBe("invalid");
  });
});

describe("effects per owner", () => {
  it("groups the API's codes by their prefix in a fixed owner order", () => {
    expect(ownerOf("FEE_RECEIPT_VOIDED")).toBe("fees");
    expect(ownerOf("SCHOOL_SETTLEMENT_REVERSED")).toBe("settlements");
    expect(ownerOf("SOMETHING_NEW")).toBe("other");
    expect(effectsByOwner(["SCHOOL_SETTLEMENT_REVERSED", "FEE_RECEIPT_VOIDED", "FEE_INVOICE_REOPENED"])).toEqual([
      { owner: "fees", effects: ["FEE_RECEIPT_VOIDED", "FEE_INVOICE_REOPENED"] },
      { owner: "settlements", effects: ["SCHOOL_SETTLEMENT_REVERSED"] },
    ]);
    expect(effectsByOwner([])).toEqual([]);
  });

  it("knows the effect and payable codes it has words for", () => {
    expect(isKnownEffect("BILLING_PERIOD_TAKEN_BACK")).toBe(true);
    expect(isKnownEffect("TEST_EFFECT")).toBe(false);
    expect(payableKey("PLATFORM_INVOICE")).toBe("PLATFORM_INVOICE");
    expect(payableKey("TEST_CHARGE")).toBe("other");
  });
});
