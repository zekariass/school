/**
 * The pure rules of the tutor's payout screens (M49w). They only shape what the API sent into words and checks that save a round
 * trip; the API stays the authority (it answers its own 409/422 with `problem.detail`, which the screens show). Nothing here
 * decides who may be paid, how much, or when.
 */
import { parseMoney } from "@/lib/fees/money";
import { ACCOUNT_REJECT_REASONS, ACCOUNT_STATUSES, PAYOUT_FAIL_REASONS, PAYOUT_REJECT_REASONS, type Payout, type PayoutAccount, type PayoutAccountStatus, type PayoutMethod, type PayoutStatus, type PayoutTerms, type PayoutTermsAnswer } from "./types";

// --- the account number ------------------------------------------------------------------------------------------------

/** What the API accepts of any number when the method has no pattern of its own, and the bounds of the request. */
export const DEFAULT_NUMBER = /^[A-Z0-9]{4,34}$/;
export const NUMBER_FIELD_MIN = 4;
export const NUMBER_FIELD_MAX = 60;
export const HOLDER_MIN = 2;
export const HOLDER_MAX = 100;

/** Spaces, dashes and the like carry no meaning in an account number; letters are upper case (as the API stores them). */
export function normalizeAccountNumber(text: string): string {
  return text.replace(/[\s  ‐-―-]/g, "").toUpperCase();
}

export type NumberProblem = "required" | "characters" | "length" | "pattern";

/**
 * Checks a typed number against the method's own pattern (the API's `accountPattern`, a regular expression kept by platform
 * finance and matched with a step budget on the server) or, without one, 4 to 34 letters and digits. A pattern the browser cannot
 * read is ignored (the API checks it anyway). Returns the problem, or null when the number looks right.
 */
export function accountNumberProblem(text: string, method: Pick<PayoutMethod, "accountPattern"> | undefined): NumberProblem | null {
  const number = normalizeAccountNumber(text);
  if (number === "") return "required";
  if (!/^[A-Z0-9]+$/.test(number)) return "characters";
  if (number.length < NUMBER_FIELD_MIN || number.length > NUMBER_FIELD_MAX) return "length";
  const pattern = method?.accountPattern?.trim();
  if (pattern) {
    try {
      // A finance-authored pattern bounded on the server; a value this short cannot make a sane one run long.
      return new RegExp(pattern).test(number) ? null : "pattern";
    } catch {
      return DEFAULT_NUMBER.test(number) ? null : "length";
    }
  }
  return DEFAULT_NUMBER.test(number) ? null : "length";
}

export type NumberHint = { kind: "digits"; min: number; max: number } | { kind: "default" };

/**
 * A plain-words hint from the method's pattern: only the common shape "digits, from a to b" is turned into words; anything else
 * says the generic hint (the pattern itself is never shown to a person).
 */
export function numberHint(pattern: string | undefined | null): NumberHint {
  const match = /^\^?(?:\[0-9\]|\\d)\{(\d{1,2})(?:,(\d{1,2}))?\}\$?$/.exec((pattern ?? "").trim());
  if (!match) return { kind: "default" };
  const min = Number(match[1]);
  const max = match[2] ? Number(match[2]) : min;
  return min >= 1 && max >= min ? { kind: "digits", min, max } : { kind: "default" };
}

export type HolderProblem = "required" | "length";

export function holderProblem(text: string): HolderProblem | null {
  const length = [...text.trim()].length;
  if (length === 0) return "required";
  return length < HOLDER_MIN || length > HOLDER_MAX ? "length" : null;
}

/** The methods the tutor may add an account for: the API sends the country's enabled ones, in its order. */
export const enabledMethods = (methods: readonly PayoutMethod[]): PayoutMethod[] => methods.filter((method) => method.enabled !== false);

// --- accounts ----------------------------------------------------------------------------------------------------------

export const knownAccountStatus = (status: string | undefined): PayoutAccountStatus => (ACCOUNT_STATUSES as readonly string[]).includes(status ?? "") ? (status as PayoutAccountStatus) : "UNVERIFIED";

export type Tone = "good" | "bad" | "neutral";

export function accountTone(status: PayoutAccountStatus): Tone {
  return status === "VERIFIED" ? "good" : status === "REJECTED" ? "bad" : "neutral";
}

/** The accounts a payout may go to: the verified ones that are still there. */
export const verifiedAccounts = (accounts: readonly PayoutAccount[]): PayoutAccount[] => accounts.filter((account) => account.status === "VERIFIED" && !account.removed);

const knownCode = <T extends string>(code: string | undefined, list: readonly T[]): T | "OTHER" => ((list as readonly string[]).includes(code ?? "") ? (code as T) : "OTHER");
export const accountRejectReason = (code: string | undefined) => knownCode(code, ACCOUNT_REJECT_REASONS);
export const payoutRejectReason = (code: string | undefined) => knownCode(code, PAYOUT_REJECT_REASONS);
export const payoutFailReason = (code: string | undefined) => knownCode(code, PAYOUT_FAIL_REASONS);

// --- requests ----------------------------------------------------------------------------------------------------------

export const isOpen = (status: PayoutStatus | undefined): boolean => status === "REQUESTED" || status === "UNDER_REVIEW" || status === "APPROVED";

/** The tutor's open request (the API allows one at a time), if the loaded list holds it. */
export const openPayout = (items: readonly Payout[]): Payout | undefined => items.find((item) => isOpen(item.status));

/** Only a request nobody at finance has touched can be taken back (the API checks again under its lock). */
export const canWithdraw = (payout: Payout): boolean => payout.status === "REQUESTED";

/** The terms with every field there (a missing figure reads as nothing to ask for). */
export const termsOf = (answer: PayoutTermsAnswer): PayoutTerms => ({
  countryCode: answer.countryCode ?? "",
  currencyCode: answer.currencyCode ?? "",
  minimumMinor: answer.minimumMinor ?? 0,
  availableMinor: answer.availableMinor ?? 0,
});

export type AmountProblem = "required" | "invalid" | "belowMinimum" | "aboveAvailable";

/** What the person typed as an amount of the terms' currency: whole minor units, or the first problem found. */
export function parseAmount(text: string, terms: Pick<PayoutTerms, "currencyCode" | "minimumMinor" | "availableMinor">): { minor: number } | { problem: AmountProblem } {
  if (text.trim() === "") return { problem: "required" };
  const minor = parseMoney(text, terms.currencyCode);
  if (minor === null || minor <= 0) return { problem: "invalid" };
  if (minor < terms.minimumMinor) return { problem: "belowMinimum" };
  if (minor > terms.availableMinor) return { problem: "aboveAvailable" };
  return { minor };
}

export type RequestState = "ready" | "open" | "noAccount" | "notEnough";

/** Whether the request form can be offered, and if not why (the API refuses again for each of these). */
export function requestState(input: { terms: PayoutTerms; accounts: readonly PayoutAccount[]; open: Payout | undefined }): RequestState {
  if (input.open) return "open";
  if (verifiedAccounts(input.accounts).length === 0) return "noAccount";
  if (input.terms.availableMinor <= 0 || input.terms.availableMinor < input.terms.minimumMinor) return "notEnough";
  return "ready";
}

// --- the timeline --------------------------------------------------------------------------------------------------------

export const knownPayoutStatus = (status: string | undefined): PayoutStatus => ((["REQUESTED", "UNDER_REVIEW", "APPROVED", "PAID", "REJECTED", "FAILED", "WITHDRAWN"] as const) as readonly string[]).includes(status ?? "") ? (status as PayoutStatus) : "REQUESTED";

export function payoutTone(status: PayoutStatus): Tone {
  if (status === "PAID") return "good";
  if (status === "REJECTED" || status === "FAILED") return "bad";
  return "neutral";
}

export type StepKey = "requested" | "approved" | "paid" | "rejected" | "failed" | "withdrawn";
export type StepState = "done" | "current" | "todo" | "stopped";
export interface Step {
  key: StepKey;
  state: StepState;
  at?: string | undefined;
}

/** The sentence that says where a request is, in plain words (a catalog key under `payouts.summary`). */
export type Summary = "requested" | "underReview" | "underReviewSecond" | "approved" | "paid" | "rejected" | "failed" | "withdrawn";

export function summaryOf(payout: Payout): Summary {
  switch (knownPayoutStatus(payout.status)) {
    case "REQUESTED":
      return "requested";
    case "UNDER_REVIEW":
      return payout.secondApprovalRequired && payout.approvedAt ? "underReviewSecond" : "underReview";
    case "APPROVED":
      return "approved";
    case "PAID":
      return "paid";
    case "REJECTED":
      return "rejected";
    case "FAILED":
      return "failed";
    case "WITHDRAWN":
      return "withdrawn";
  }
}

/**
 * The steps a request goes through, for the timeline: asked, approved by platform finance, paid; a request that ends otherwise
 * stops at its end (declined, came back, withdrawn). Times are the API's; a step without one is shown without a date.
 */
export function timelineOf(payout: Payout): Step[] {
  const status = knownPayoutStatus(payout.status);
  const approvedAt = payout.secondApprovedAt ?? payout.approvedAt;
  const asked: Step = { key: "requested", state: "done", at: payout.requestedAt };
  switch (status) {
    case "REQUESTED":
    case "UNDER_REVIEW":
      return [asked, { key: "approved", state: "current" }, { key: "paid", state: "todo" }];
    case "APPROVED":
      return [asked, { key: "approved", state: "done", at: approvedAt }, { key: "paid", state: "current" }];
    case "PAID":
      return [asked, { key: "approved", state: "done", at: approvedAt }, { key: "paid", state: "done", at: payout.paidAt }];
    case "REJECTED":
      return [asked, { key: "rejected", state: "stopped", at: payout.rejectedAt }];
    case "FAILED":
      return [asked, { key: "approved", state: "done", at: approvedAt }, { key: "paid", state: "done", at: payout.paidAt }, { key: "failed", state: "stopped", at: payout.failedAt }];
    case "WITHDRAWN":
      return [asked, { key: "withdrawn", state: "stopped", at: payout.withdrawnAt }];
  }
}
