import { messages } from "@school/i18n";
import { describe, expect, it } from "vitest";
import { knownProvider, knownRefundReason } from "./labels";

describe("codes shown as words (browser walk: 'Paid with SIMULATED', 'CANCELLED_BY_FAMILY')", () => {
  it("knows its providers and calls any other one neutral", () => {
    expect(knownProvider("SIMULATED")).toBe("SIMULATED");
    expect(knownProvider("CHAPA")).toBe("CHAPA");
    expect(knownProvider("A_NEW_ONE")).toBe("unknown");
    expect(knownProvider(undefined)).toBe("unknown");
  });

  it("knows its refund reasons and calls any other one neutral", () => {
    expect(knownRefundReason("CANCELLED_BY_FAMILY")).toBe("CANCELLED_BY_FAMILY");
    expect(knownRefundReason("SOMETHING_NEW")).toBe("unknown");
    expect(knownRefundReason(null)).toBe("unknown");
  });

  it.each(["en", "am"] as const)("has a text for every code in %s, and none shows a raw code", (locale) => {
    const m = messages[locale] as unknown as { common: { paymentProviders: Record<string, string> }; lessons: { ops: { refundRow: { reasons: Record<string, string> } } } };
    for (const key of ["SIMULATED", "CHAPA", "ARIFPAY", "unknown"]) expect(m.common.paymentProviders[key], key).toBeTruthy();
    for (const key of ["CANCELLED_BY_FAMILY", "CANCELLED_BY_TUTOR", "CANCELLED_BY_PLATFORM", "TUTOR_ABSENT", "DISPUTE_UPHELD", "BASIS_GONE", "LATE_PAYMENT_NOT_OFFERED", "LATE_PAYMENT_SLOT_GONE", "ENROLMENT_MOVES", "SERVICE_FAILURE", "SAFETY", "PLATFORM_ERROR", "GOODWILL", "OTHER", "unknown"]) {
      const text = m.lessons.ops.refundRow.reasons[key];
      expect(text, key).toBeTruthy();
      expect(text).not.toMatch(/^[A-Z_]{4,}$/);
    }
  });
});
