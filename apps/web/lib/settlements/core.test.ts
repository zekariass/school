import { describe, expect, it } from "vitest";
import {
  accountProblems,
  canRevealNumber,
  normalizedAccountNumber,
  payoutActions,
  rejectReasonsFor,
  totalsByCurrency,
  transferReferenceProblem,
} from "./core";

describe("payoutActions", () => {
  it("offers approval of a new payout and reject", () => {
    expect(payoutActions({ status: "CREATED", secondApprovalRequired: false })).toEqual(["approve", "reject"]);
  });

  it("does not offer the second approval to the first approver", () => {
    const payout = { status: "UNDER_REVIEW" as const, secondApprovalRequired: true, approvedBy: "u1" };
    expect(payoutActions(payout, "u1")).toEqual(["reject"]);
    expect(payoutActions(payout, "u2")).toEqual(["secondApprove", "reject"]);
  });

  it("records the transfer of an approved payout, a return of a paid one, and nothing for a closed one", () => {
    expect(payoutActions({ status: "APPROVED", secondApprovalRequired: false })).toEqual(["paid", "reject"]);
    expect(payoutActions({ status: "PAID", secondApprovalRequired: false })).toEqual(["failed"]);
    expect(payoutActions({ status: "REJECTED", secondApprovalRequired: false })).toEqual([]);
    expect(payoutActions({ status: "FAILED", secondApprovalRequired: false })).toEqual([]);
  });
});

describe("rules of the forms", () => {
  it("rejects an approved payout only as not transferred", () => {
    expect(rejectReasonsFor("APPROVED")).toEqual(["NOT_TRANSFERRED"]);
    expect(rejectReasonsFor("CREATED")).not.toContain("NOT_TRANSFERRED");
  });

  it("reads a number in full only while the account waits for its check", () => {
    expect(canRevealNumber("UNVERIFIED")).toBe(true);
    expect(canRevealNumber("VERIFIED")).toBe(false);
    expect(canRevealNumber(undefined)).toBe(false);
  });

  it("checks a transfer reference like the API", () => {
    expect(transferReferenceProblem(" ")).toBe("required");
    expect(transferReferenceProblem("CBE-2026/0001")).toBeNull();
    expect(transferReferenceProblem("a".repeat(101))).toBe("tooLong");
    expect(transferReferenceProblem("ref<script>")).toBe("characters");
  });

  it("normalizes and checks an account form", () => {
    expect(normalizedAccountNumber("1000 2837-4655 abcd")).toBe("100028374655ABCD");
    expect(accountProblems({ bankName: "B", holderName: "School", accountNumber: "12" })).toEqual(["bankName", "accountNumber"]);
    expect(accountProblems({ bankName: "Bank", holderName: "School", accountNumber: "1000-2837" })).toEqual([]);
  });

  it("adds money only within one currency", () => {
    const totals = totalsByCurrency(
      [
        { currencyCode: "AAA", amount: 5 },
        { currencyCode: "BBB", amount: 7 },
        { currencyCode: "AAA", amount: 1 },
      ],
      (row) => row.amount,
    );
    expect(Object.fromEntries(totals)).toEqual({ AAA: 6, BBB: 7 });
  });
});
