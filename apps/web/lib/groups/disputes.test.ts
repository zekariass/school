import { describe, expect, it } from "vitest";
import {
  isRefundedSession,
  openDisputesOf,
  opsEnrolmentHref,
  opsGroupDisputeHref,
  refundSelectionTotal,
  refundableSessions,
  sessionDisputeState,
} from "./rules";

/** M47c: what the family, the tutor and the console show of disputes of held sessions and refunds after settlement (pure rules). */
describe("group session disputes and refunds after settlement", () => {
  it("shows the family's dispute as the API states it, never more", () => {
    expect(sessionDisputeState({})).toBe("none");
    expect(sessionDisputeState({ dispute: { status: "OPEN", reasonCode: "OTHER" } })).toBe("open");
    expect(sessionDisputeState({ dispute: { status: "DECIDED", outcome: "REFUNDED" } })).toBe("refunded");
    expect(sessionDisputeState({ dispute: { status: "DECIDED", outcome: "COMPLETED" } })).toBe("completed");
  });

  it("counts a held session whose share was refunded as refunded", () => {
    expect(isRefundedSession({ status: "COMPLETED", paid: true, refunded: true })).toBe(true);
    expect(isRefundedSession({ status: "COMPLETED", paid: true, refunded: false })).toBe(false);
    expect(isRefundedSession({ status: "TUTOR_ABSENT", paid: true })).toBe(true);
  });

  it("offers finance only the sessions the API marks refundable and sums only their shares", () => {
    const sessions = [
      { sessionId: "b", seq: 2, shareMinor: 40_000, refundable: true },
      { sessionId: "a", seq: 1, shareMinor: 40_000, refundable: false },
      { sessionId: "c", seq: 3, shareMinor: 40_001, refundable: true },
    ];
    expect(refundableSessions(sessions).map((s) => s.sessionId)).toEqual(["b", "c"]);
    expect(refundSelectionTotal(sessions, new Set(["a", "b", "c"]))).toBe(80_001);
    expect(refundSelectionTotal(sessions, new Set())).toBe(0);
    expect(refundSelectionTotal(undefined, new Set(["a"]))).toBe(0);
  });

  it("counts a tutor's open disputes without saying who", () => {
    expect(openDisputesOf([{ openDisputes: 1 }, { openDisputes: 0 }, {}])).toBe(1);
    expect(openDisputesOf(undefined)).toBe(0);
  });

  it("puts ids only in the console's addresses", () => {
    expect(opsGroupDisputeHref("d1")).toBe("/platform/tutoring/group-disputes/d1");
    expect(opsEnrolmentHref("e1")).toBe("/platform/tutoring/group-enrolments/e1");
  });
});
