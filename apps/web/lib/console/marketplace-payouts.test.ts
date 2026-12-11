import { describe, expect, it } from "vitest";
import type { Payout } from "./marketplace";
import { canRevealNumber, isOpenPayout, methodProblems, payoutActions, rejectReasonsFor, transferReferenceProblem, type MethodDraft } from "./marketplace-payouts";

const ME = "0195f3a0-0000-7000-8000-00000000000a";
const OTHER = "0195f3a0-0000-7000-8000-00000000000b";
const TUTOR = "0195f3a0-0000-7000-8000-00000000000c";

const payout = (over: Partial<Payout>): Payout => ({ id: "p", tutorId: TUTOR, amountMinor: 100000, currencyCode: "KES", status: "REQUESTED", secondApprovalRequired: false, ...over });

describe("the reasons offered when rejecting a payout", () => {
  it("offers only 'not transferred' once a payout is approved (a transfer that was made is recorded as paid)", () => {
    expect(rejectReasonsFor(payout({ status: "APPROVED" }))).toEqual(["NOT_TRANSFERRED"]);
    expect(rejectReasonsFor(payout({ status: "REQUESTED" }))).not.toContain("NOT_TRANSFERRED");
    expect(rejectReasonsFor(payout({ status: "UNDER_REVIEW" }))).toContain("BALANCE_CHANGED");
  });
});

describe("the steps offered on a payout", () => {
  it("follows the status", () => {
    expect(payoutActions(payout({ status: "REQUESTED" }), ME)).toEqual(["review", "approve", "reject"]);
    expect(payoutActions(payout({ status: "UNDER_REVIEW" }), ME)).toEqual(["approve", "reject"]);
    expect(payoutActions(payout({ status: "UNDER_REVIEW", approvedBy: OTHER, secondApprovalRequired: true }), ME)).toEqual(["secondApprove", "reject"]);
    expect(payoutActions(payout({ status: "APPROVED" }), ME)).toEqual(["paid", "reject"]);
    expect(payoutActions(payout({ status: "PAID" }), ME)).toEqual(["failed"]);
    expect(payoutActions(payout({ status: "REJECTED" }), ME)).toEqual([]);
    expect(payoutActions(payout({ status: "FAILED" }), ME)).toEqual([]);
  });

  it("never offers the first approver the second approval", () => {
    expect(payoutActions(payout({ status: "UNDER_REVIEW", approvedBy: ME, secondApprovalRequired: true }), ME)).toEqual(["reject"]);
  });

  it("never offers anybody to review or approve their own payout", () => {
    expect(payoutActions(payout({ status: "REQUESTED", tutorId: ME }), ME)).toEqual(["reject"]);
    expect(payoutActions(payout({ status: "UNDER_REVIEW", tutorId: ME }), ME)).toEqual(["reject"]);
    expect(payoutActions(payout({ status: "UNDER_REVIEW", tutorId: ME, approvedBy: OTHER, secondApprovalRequired: true }), ME)).toEqual(["reject"]);
  });

  it("offers every step the status allows when the viewer is unknown (the API still refuses)", () => {
    expect(payoutActions(payout({ status: "REQUESTED" }))).toEqual(["review", "approve", "reject"]);
  });

  it("counts requested, in review and approved payouts as open", () => {
    expect(["REQUESTED", "UNDER_REVIEW", "APPROVED"].every((status) => isOpenPayout(payout({ status: status as Payout["status"] })))).toBe(true);
    expect(isOpenPayout(payout({ status: "PAID" }))).toBe(false);
  });
});

describe("the account number", () => {
  it("may be asked for only while the account is undecided and present", () => {
    expect(canRevealNumber("UNVERIFIED", false)).toBe(true);
    expect(canRevealNumber("VERIFIED", false)).toBe(false);
    expect(canRevealNumber("REJECTED", false)).toBe(false);
    expect(canRevealNumber("UNVERIFIED", true)).toBe(false);
  });
});

describe("what finance types", () => {
  it("checks a transfer reference like the API", () => {
    expect(transferReferenceProblem("")).toBe("required");
    expect(transferReferenceProblem("TRX-2026/12#44")).toBeNull();
    expect(transferReferenceProblem("a".repeat(101))).toBe("tooLong");
    expect(transferReferenceProblem("<b>")).toBe("characters");
  });

  it("checks a payout method field by field", () => {
    const ok: MethodDraft = { code: "BANK_A", countryCode: "KE", kind: "BANK", name: "Bank A", accountPattern: "^\\d{10}$", enabled: true, sortOrder: "10" };
    expect(methodProblems(ok)).toEqual([]);
    expect(methodProblems({ ...ok, code: "bank" })).toEqual(["code"]);
    expect(methodProblems({ ...ok, countryCode: "" })).toEqual(["country"]);
    expect(methodProblems({ ...ok, kind: "CASH" })).toEqual(["kind"]);
    expect(methodProblems({ ...ok, name: "A" })).toEqual(["name"]);
    expect(methodProblems({ ...ok, accountPattern: "([" })).toEqual(["pattern"]);
    expect(methodProblems({ ...ok, sortOrder: "1001" })).toEqual(["sortOrder"]);
    expect(methodProblems({ ...ok, sortOrder: "", accountPattern: "" })).toEqual([]);
  });
});
