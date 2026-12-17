import { describe, expect, it } from "vitest";
import {
  accountNumberProblem,
  accountRejectReason,
  accountTone,
  canWithdraw,
  enabledMethods,
  holderProblem,
  isOpen,
  knownAccountStatus,
  knownPayoutStatus,
  normalizeAccountNumber,
  numberHint,
  openPayout,
  parseAmount,
  payoutFailReason,
  payoutRejectReason,
  payoutTone,
  requestState,
  summaryOf,
  timelineOf,
  verifiedAccounts,
} from "./rules";
import type { Payout, PayoutAccount, PayoutMethod, PayoutTerms } from "./types";

const payout = (over: Partial<Payout> = {}): Payout => ({ id: "p1", amountMinor: 200000, currencyCode: "KES", status: "REQUESTED", secondApprovalRequired: false, requestedAt: "2026-12-11T08:00:00Z", ...over }) as Payout;
const account = (over: Partial<PayoutAccount> = {}): PayoutAccount => ({ id: "a1", methodName: "Test bank", accountMasked: "****4321", status: "VERIFIED", removed: false, ...over }) as PayoutAccount;
const terms: PayoutTerms = { countryCode: "KE", currencyCode: "KES", minimumMinor: 100000, availableMinor: 500000 };

describe("an account number", () => {
  it("drops spaces and dashes and makes letters upper case", () => {
    expect(normalizeAccountNumber(" 1000-2000 3000 ")).toBe("100020003000");
    expect(normalizeAccountNumber("ke12 ab34")).toBe("KE12AB34");
    expect(normalizeAccountNumber("1000 2000 3000")).toBe("100020003000");
  });

  it("must be letters and digits, 4 to 34 without a pattern of its own", () => {
    expect(accountNumberProblem("", undefined)).toBe("required");
    expect(accountNumberProblem(" - ", undefined)).toBe("required");
    expect(accountNumberProblem("12#45", undefined)).toBe("characters");
    expect(accountNumberProblem("123", undefined)).toBe("length");
    expect(accountNumberProblem("A".repeat(35), undefined)).toBe("length");
    expect(accountNumberProblem("1234", undefined)).toBeNull();
    expect(accountNumberProblem("ab12 cd34", {})).toBeNull();
  });

  it("follows the method's pattern when it has one, and ignores a pattern the browser cannot read", () => {
    const method = { accountPattern: "^[0-9]{10,16}$" };
    expect(accountNumberProblem("1234567890", method)).toBeNull();
    expect(accountNumberProblem("123456789", method)).toBe("pattern");
    expect(accountNumberProblem("12345678AB", method)).toBe("pattern");
    expect(accountNumberProblem("1234 5678 90", method)).toBeNull();
    expect(accountNumberProblem("1234567890", { accountPattern: "^[0-9" })).toBeNull();
    expect(accountNumberProblem("12", { accountPattern: "^[0-9" })).toBe("length");
  });

  it("says a pattern in plain words only for the common shape, never the pattern itself", () => {
    expect(numberHint("^[0-9]{10,16}$")).toEqual({ kind: "digits", min: 10, max: 16 });
    expect(numberHint("^\\d{13}$")).toEqual({ kind: "digits", min: 13, max: 13 });
    expect(numberHint("[0-9]{9}")).toEqual({ kind: "digits", min: 9, max: 9 });
    expect(numberHint("^[A-Z]{2}[0-9]{8}$")).toEqual({ kind: "default" });
    expect(numberHint("^[0-9]{16,10}$")).toEqual({ kind: "default" });
    expect(numberHint(undefined)).toEqual({ kind: "default" });
    expect(numberHint(null)).toEqual({ kind: "default" });
  });

  it("needs a holder's name of 2 to 100 characters", () => {
    expect(holderProblem("")).toBe("required");
    expect(holderProblem("  ")).toBe("required");
    expect(holderProblem("A")).toBe("length");
    expect(holderProblem("Abebe Kebede")).toBeNull();
    expect(holderProblem("x".repeat(101))).toBe("length");
  });

  it("offers the enabled methods the API sent", () => {
    const methods = [{ code: "A", enabled: true }, { code: "B", enabled: false }, { code: "C" }] as PayoutMethod[];
    expect(enabledMethods(methods).map((m) => m.code)).toEqual(["A", "C"]);
  });
});

describe("accounts", () => {
  it("knows its three states and reads anything else as not yet checked", () => {
    expect(knownAccountStatus("VERIFIED")).toBe("VERIFIED");
    expect(knownAccountStatus("REJECTED")).toBe("REJECTED");
    expect(knownAccountStatus("SOMETHING_NEW")).toBe("UNVERIFIED");
    expect([accountTone("VERIFIED"), accountTone("REJECTED"), accountTone("UNVERIFIED")]).toEqual(["good", "bad", "neutral"]);
  });

  it("pays only to a verified account that is still there", () => {
    const list = [account({ id: "a" }), account({ id: "b", status: "UNVERIFIED" }), account({ id: "c", status: "REJECTED" }), account({ id: "d", removed: true })];
    expect(verifiedAccounts(list).map((a) => a.id)).toEqual(["a"]);
  });

  it("reads a reason it does not know as 'other'", () => {
    expect(accountRejectReason("NAME_MISMATCH")).toBe("NAME_MISMATCH");
    expect(accountRejectReason("NEW")).toBe("OTHER");
    expect(accountRejectReason(undefined)).toBe("OTHER");
    expect(payoutRejectReason("NOT_TRANSFERRED")).toBe("NOT_TRANSFERRED");
    expect(payoutRejectReason("ACCOUNT_ERASED")).toBe("ACCOUNT_ERASED");
    expect(payoutRejectReason("x")).toBe("OTHER");
    expect(payoutFailReason("WRONG_ACCOUNT")).toBe("WRONG_ACCOUNT");
    expect(payoutFailReason(undefined)).toBe("OTHER");
  });
});

describe("an amount", () => {
  it("is read in the currency's minor units and held to the minimum and to what is available", () => {
    expect(parseAmount("", terms)).toEqual({ problem: "required" });
    expect(parseAmount("abc", terms)).toEqual({ problem: "invalid" });
    expect(parseAmount("0", terms)).toEqual({ problem: "invalid" });
    expect(parseAmount("999.99", terms)).toEqual({ problem: "belowMinimum" });
    expect(parseAmount("1,000.00", terms)).toEqual({ minor: 100000 });
    expect(parseAmount("1000", terms)).toEqual({ minor: 100000 });
    expect(parseAmount("5000.00", terms)).toEqual({ minor: 500000 });
    expect(parseAmount("5000.01", terms)).toEqual({ problem: "aboveAvailable" });
    expect(parseAmount("12.3456", terms)).toEqual({ problem: "invalid" });
  });

  it("respects a currency without decimals", () => {
    const whole: PayoutTerms = { countryCode: "XX", currencyCode: "JPY", minimumMinor: 1000, availableMinor: 50000 };
    expect(parseAmount("1000", whole)).toEqual({ minor: 1000 });
    expect(parseAmount("999", whole)).toEqual({ problem: "belowMinimum" });
  });
});

describe("when a request can be made", () => {
  it("is ready with a verified account, no open request and at least the minimum", () => {
    expect(requestState({ terms, accounts: [account()], open: undefined })).toBe("ready");
  });
  it("is blocked by an open request first, then by no verified account, then by too little", () => {
    expect(requestState({ terms, accounts: [account()], open: payout() })).toBe("open");
    expect(requestState({ terms, accounts: [account({ status: "UNVERIFIED" })], open: undefined })).toBe("noAccount");
    expect(requestState({ terms, accounts: [], open: undefined })).toBe("noAccount");
    expect(requestState({ terms: { ...terms, availableMinor: 99999 }, accounts: [account()], open: undefined })).toBe("notEnough");
    expect(requestState({ terms: { ...terms, availableMinor: 0, minimumMinor: 0 }, accounts: [account()], open: undefined })).toBe("notEnough");
  });
});

describe("requests and their steps", () => {
  it("counts a request as open until it is paid, declined or withdrawn", () => {
    expect(["REQUESTED", "UNDER_REVIEW", "APPROVED"].every((s) => isOpen(s as never))).toBe(true);
    expect(["PAID", "REJECTED", "FAILED", "WITHDRAWN"].some((s) => isOpen(s as never))).toBe(false);
    expect(openPayout([payout({ id: "x", status: "PAID" }), payout({ id: "y", status: "UNDER_REVIEW" })])?.id).toBe("y");
    expect(openPayout([payout({ status: "WITHDRAWN" })])).toBeUndefined();
  });

  it("offers Withdraw for a request that is only requested, and for nothing else", () => {
    expect(canWithdraw(payout({ status: "REQUESTED" }))).toBe(true);
    for (const status of ["UNDER_REVIEW", "APPROVED", "PAID", "REJECTED", "FAILED", "WITHDRAWN"] as const) expect(canWithdraw(payout({ status }))).toBe(false);
  });

  it("knows its seven states and tones", () => {
    expect(knownPayoutStatus("WITHDRAWN")).toBe("WITHDRAWN");
    expect(knownPayoutStatus("NEW")).toBe("REQUESTED");
    expect([payoutTone("PAID"), payoutTone("REJECTED"), payoutTone("FAILED"), payoutTone("WITHDRAWN"), payoutTone("REQUESTED")]).toEqual(["good", "bad", "bad", "neutral", "neutral"]);
  });

  it("says where a request is in plain words, with the second approval named", () => {
    expect(summaryOf(payout())).toBe("requested");
    expect(summaryOf(payout({ status: "UNDER_REVIEW" }))).toBe("underReview");
    expect(summaryOf(payout({ status: "UNDER_REVIEW", secondApprovalRequired: true, approvedAt: "2026-12-11T09:00:00Z" }))).toBe("underReviewSecond");
    expect(summaryOf(payout({ status: "UNDER_REVIEW", secondApprovalRequired: true }))).toBe("underReview");
    expect(summaryOf(payout({ status: "APPROVED" }))).toBe("approved");
    expect(summaryOf(payout({ status: "PAID" }))).toBe("paid");
    expect(summaryOf(payout({ status: "REJECTED" }))).toBe("rejected");
    expect(summaryOf(payout({ status: "FAILED" }))).toBe("failed");
    expect(summaryOf(payout({ status: "WITHDRAWN" }))).toBe("withdrawn");
  });

  const keys = (steps: ReturnType<typeof timelineOf>) => steps.map((s) => `${s.key}:${s.state}`);

  it("draws the steps of each state", () => {
    expect(keys(timelineOf(payout()))).toEqual(["requested:done", "approved:current", "paid:todo"]);
    expect(keys(timelineOf(payout({ status: "UNDER_REVIEW" })))).toEqual(["requested:done", "approved:current", "paid:todo"]);
    expect(keys(timelineOf(payout({ status: "APPROVED", approvedAt: "2026-12-11T09:00:00Z" })))).toEqual(["requested:done", "approved:done", "paid:current"]);
    expect(keys(timelineOf(payout({ status: "PAID", paidAt: "2026-12-12T09:00:00Z" })))).toEqual(["requested:done", "approved:done", "paid:done"]);
    expect(keys(timelineOf(payout({ status: "REJECTED" })))).toEqual(["requested:done", "rejected:stopped"]);
    expect(keys(timelineOf(payout({ status: "FAILED" })))).toEqual(["requested:done", "approved:done", "paid:done", "failed:stopped"]);
    expect(keys(timelineOf(payout({ status: "WITHDRAWN" })))).toEqual(["requested:done", "withdrawn:stopped"]);
  });

  it("dates a step with the API's time, the second approval's when there was one", () => {
    const steps = timelineOf(payout({ status: "APPROVED", approvedAt: "2026-12-11T09:00:00Z", secondApprovedAt: "2026-12-11T10:00:00Z" }));
    expect(steps[1]?.at).toBe("2026-12-11T10:00:00Z");
    expect(steps[0]?.at).toBe("2026-12-11T08:00:00Z");
    expect(timelineOf(payout({ status: "WITHDRAWN", withdrawnAt: "2026-12-11T08:30:00Z" }))[1]?.at).toBe("2026-12-11T08:30:00Z");
  });
});
