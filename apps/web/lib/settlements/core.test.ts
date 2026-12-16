import { describe, expect, it } from "vitest";
import {
  accountProblems,
  canRevealNumber,
  normalizedAccountNumber,
  mayGiveSecondApproval,
  payoutActions,
  rejectReasonsFor,
  totalsByCurrency,
  transferReferenceProblem,
} from "./core";

describe("payoutActions", () => {
  it("offers the first approval of a new payout (also to its creator) and reject", () => {
    expect(payoutActions({ status: "CREATED", createdBy: "u1" }, "u1")).toEqual(["approve", "reject"]);
    expect(payoutActions({ status: "CREATED" })).toEqual(["approve", "reject"]);
  });

  it("offers the second approval only to somebody who is neither the creator nor the first approver", () => {
    const payout = { status: "UNDER_REVIEW" as const, createdBy: "u1", approvedBy: "u2" };
    expect(payoutActions(payout, "u1")).toEqual(["reject"]);
    expect(payoutActions(payout, "u2")).toEqual(["reject"]);
    expect(payoutActions(payout, "u3")).toEqual(["secondApprove", "reject"]);
    // the creator gave the first approval: anybody else gives the second
    const own = { status: "UNDER_REVIEW" as const, createdBy: "u1", approvedBy: "u1" };
    expect(payoutActions(own, "u1")).toEqual(["reject"]);
    expect(payoutActions(own, "u2")).toEqual(["secondApprove", "reject"]);
  });

  it("never skips the second approval", () => {
    expect(payoutActions({ status: "CREATED" }, "u1")).not.toContain("paid");
    expect(mayGiveSecondApproval({ status: "CREATED", createdBy: "u1" }, "u2")).toBe(false);
    expect(mayGiveSecondApproval({ status: "UNDER_REVIEW", approvedBy: "u1", secondApprovedBy: "u3" }, "u2")).toBe(false);
    expect(mayGiveSecondApproval({ status: "UNDER_REVIEW", approvedBy: "u1" })).toBe(true);
  });

  it("records the transfer of an approved payout, a return of a paid one, and nothing for a closed one", () => {
    expect(payoutActions({ status: "APPROVED" })).toEqual(["paid", "reject"]);
    expect(payoutActions({ status: "PAID" })).toEqual(["failed"]);
    expect(payoutActions({ status: "REJECTED" })).toEqual([]);
    expect(payoutActions({ status: "FAILED" })).toEqual([]);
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
