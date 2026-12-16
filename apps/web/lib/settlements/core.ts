/**
 * Pure rules of the school payout screens (D46), free of API and React code so they are tested on their own. They only keep buttons that
 * cannot work off the screen and say what is wrong with a typed value; the API decides every step again (`settlement.*` problems) and its
 * sentence is shown.
 */

export type PayoutStatus = "CREATED" | "UNDER_REVIEW" | "APPROVED" | "PAID" | "REJECTED" | "FAILED";
export type PayoutRejectReason = "ACCOUNT_PROBLEM" | "BALANCE_CHANGED" | "UNDER_INVESTIGATION" | "DUPLICATE" | "NOT_TRANSFERRED" | "OTHER";
export type PayoutFailReason = "RETURNED_BY_BANK" | "ACCOUNT_CLOSED" | "WRONG_ACCOUNT" | "OTHER";
export type AccountStatus = "UNVERIFIED" | "VERIFIED" | "REJECTED";
export type AccountRejectReason = "NAME_MISMATCH" | "ACCOUNT_NOT_FOUND" | "NOT_THE_SCHOOLS_ACCOUNT" | "DOCUMENTS_NEEDED" | "OTHER";
export type EntryType = "PAYMENT" | "PROCESSING_COST" | "REVERSAL" | "PROCESSING_COST_REVERSAL" | "PAYOUT" | "PAYOUT_RETURNED";

export const PAYOUT_STATUSES: readonly PayoutStatus[] = ["CREATED", "UNDER_REVIEW", "APPROVED", "PAID", "REJECTED", "FAILED"];
export const ACCOUNT_STATUSES: readonly AccountStatus[] = ["UNVERIFIED", "VERIFIED", "REJECTED"];
export const ACCOUNT_REJECT_REASONS: readonly AccountRejectReason[] = ["NAME_MISMATCH", "ACCOUNT_NOT_FOUND", "NOT_THE_SCHOOLS_ACCOUNT", "DOCUMENTS_NEEDED", "OTHER"];
export const FAIL_REASONS: readonly PayoutFailReason[] = ["RETURNED_BY_BANK", "ACCOUNT_CLOSED", "WRONG_ACCOUNT", "OTHER"];
const REASONS_BEFORE_APPROVAL: readonly PayoutRejectReason[] = ["ACCOUNT_PROBLEM", "BALANCE_CHANGED", "UNDER_INVESTIGATION", "DUPLICATE", "OTHER"];

/** What the rules need of a payout (the API's `SchoolPayout`). */
export interface PayoutFacts {
  status: PayoutStatus;
  createdBy?: string | null;
  approvedBy?: string | null;
  secondApprovedBy?: string | null;
}

export type PayoutAction = "approve" | "secondApprove" | "reject" | "paid" | "failed";

/**
 * The steps platform finance is offered on a payout, in the order of the buttons. Every payout needs two approvals (owner decision, 16 December
 * 2026): `approve` moves a new payout to UNDER_REVIEW (the creator may give it) and `secondApprove` to APPROVED. `viewerId` is the signed-in
 * account (from `/me`): neither the creator nor the first approver is offered the second approval. Who registered the school's account is not
 * known here (the API answers 409 `settlement.payout_own`).
 */
export function payoutActions(payout: PayoutFacts, viewerId?: string): PayoutAction[] {
  switch (payout.status) {
    case "CREATED":
      return ["approve", "reject"];
    case "UNDER_REVIEW":
      return mayGiveSecondApproval(payout, viewerId) ? ["secondApprove", "reject"] : ["reject"];
    case "APPROVED":
      return ["paid", "reject"];
    case "PAID":
      return ["failed"];
    default:
      return [];
  }
}

/**
 * Whether the viewer may give the second approval: the payout waits for it and the viewer is neither its creator nor its first approver (the
 * API answers 409 `settlement.payout_second_person` otherwise). Without a known viewer the button is offered and the API decides.
 */
export function mayGiveSecondApproval(payout: PayoutFacts, viewerId?: string): boolean {
  if (payout.status !== "UNDER_REVIEW" || payout.secondApprovedBy) return false;
  if (!viewerId) return true;
  return payout.approvedBy !== viewerId && payout.createdBy !== viewerId;
}

/** An APPROVED payout may have been transferred already, so it is rejected only as NOT_TRANSFERRED; before that every other reason. */
export function rejectReasonsFor(status: PayoutStatus): readonly PayoutRejectReason[] {
  return status === "APPROVED" ? ["NOT_TRANSFERRED"] : REASONS_BEFORE_APPROVAL;
}

export function isOpenPayout(status: PayoutStatus): boolean {
  return status === "CREATED" || status === "UNDER_REVIEW" || status === "APPROVED";
}

/** The full number is asked for only while the account waits for its check (the API answers 409 otherwise). */
export function canRevealNumber(status: AccountStatus | undefined): boolean {
  return status === "UNVERIFIED";
}

export type Tone = "neutral" | "good" | "warn" | "bad";

export function payoutTone(status: PayoutStatus): Tone {
  if (status === "PAID") return "good";
  if (status === "FAILED") return "bad";
  if (status === "REJECTED") return "neutral";
  return "warn";
}

export function accountTone(status: AccountStatus): Tone {
  return status === "VERIFIED" ? "good" : status === "REJECTED" ? "bad" : "warn";
}

/** The longest transfer reference the API takes. */
export const TRANSFER_REFERENCE_MAX = 100;

/** What is wrong with a typed transfer reference, or null (the API checks it again: 400 `settlement.payout_reference_invalid`). */
export function transferReferenceProblem(text: string): "required" | "tooLong" | "characters" | null {
  const trimmed = text.trim();
  if (trimmed === "") return "required";
  if ([...trimmed].length > TRANSFER_REFERENCE_MAX) return "tooLong";
  return /^[A-Za-z0-9 ._/#:-]+$/.test(trimmed) ? null : "characters";
}

/** An account number as the API keeps it: spaces and dashes removed, upper case. */
export function normalizedAccountNumber(raw: string): string {
  return raw.replace(/[\s-]/g, "").toUpperCase();
}

export interface AccountDraft {
  bankName: string;
  holderName: string;
  accountNumber: string;
}

export type AccountProblem = "bankName" | "holderName" | "accountNumber";

/** What is wrong with the account form, field by field (empty when it can be sent; the API checks it again). */
export function accountProblems(draft: AccountDraft): AccountProblem[] {
  const out: AccountProblem[] = [];
  const bank = [...draft.bankName.trim()].length;
  if (bank < 2 || bank > 80) out.push("bankName");
  const holder = [...draft.holderName.trim()].length;
  if (holder < 2 || holder > 100) out.push("holderName");
  if (!/^[A-Z0-9]{4,34}$/.test(normalizedAccountNumber(draft.accountNumber))) out.push("accountNumber");
  return out;
}

/** Money adds up only within one currency: the totals of a list of balances, per currency (never across them). */
export function totalsByCurrency<T extends { currencyCode: string }>(rows: readonly T[], pick: (row: T) => number): Map<string, number> {
  const totals = new Map<string, number>();
  for (const row of rows) totals.set(row.currencyCode, (totals.get(row.currencyCode) ?? 0) + pick(row));
  return totals;
}
