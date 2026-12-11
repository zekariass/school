/**
 * Which steps finance is offered on a payout request (M49w), from its status and flags only. The API decides every step again
 * (409 `tutoring.payout_invalid_state`, `tutoring.payout_own`, `tutoring.payout_second_person`, ...) and its sentence is shown; this
 * only keeps buttons that cannot work off the screen: nobody is offered to approve their own payout, and the first approver is not
 * offered the second approval.
 */
import type { AccountStatus, Payout, PayoutRejectReason } from "./marketplace";

/** The reasons before the approval (NOT_TRANSFERRED is only for an APPROVED payout). Kept here so this module stays free of API code. */
const REASONS_BEFORE_APPROVAL: readonly PayoutRejectReason[] = ["ACCOUNT_PROBLEM", "BALANCE_CHANGED", "UNDER_INVESTIGATION", "DUPLICATE", "OTHER"];

export type PayoutAction = "review" | "approve" | "secondApprove" | "reject" | "paid" | "failed";

/** The steps, in the order of the buttons. `viewerId` is the signed-in account (from `/me`), when known. */
export function payoutActions(payout: Payout, viewerId?: string): PayoutAction[] {
  const own = !!viewerId && payout.tutorId === viewerId;
  const firstApprover = !!viewerId && payout.approvedBy === viewerId;
  const out: PayoutAction[] = [];
  switch (payout.status) {
    case "REQUESTED":
      if (!own) out.push("review", "approve");
      out.push("reject");
      break;
    case "UNDER_REVIEW":
      if (!payout.approvedBy) {
        if (!own) out.push("approve");
      } else if (payout.secondApprovalRequired && !payout.secondApprovedBy) {
        if (!own && !firstApprover) out.push("secondApprove");
      }
      out.push("reject");
      break;
    case "APPROVED":
      out.push("paid", "reject");
      break;
    case "PAID":
      out.push("failed");
      break;
    default:
      break;
  }
  return out;
}

/**
 * The reasons offered when rejecting: an APPROVED payout may have been transferred already, so it is rejected only as NOT_TRANSFERRED
 * (a transfer that was made is recorded as paid); before the approval every other reason.
 */
export function rejectReasonsFor(payout: Payout): readonly PayoutRejectReason[] {
  if (payout.status === "APPROVED") return ["NOT_TRANSFERRED"];
  return REASONS_BEFORE_APPROVAL;
}

/** True while a payout is still open (its amount is held from the tutor's available balance). */
export function isOpenPayout(payout: Payout): boolean {
  return payout.status === "REQUESTED" || payout.status === "UNDER_REVIEW" || payout.status === "APPROVED";
}

/** Whether the full number of an account may be asked for: only while it is not decided (the API answers 409 otherwise). */
export function canRevealNumber(status: AccountStatus | undefined, removed: boolean | undefined): boolean {
  return status === "UNVERIFIED" && !removed;
}

/** The longest transfer reference the API takes. */
export const TRANSFER_REFERENCE_MAX = 100;

/** What is wrong with a typed transfer reference, or null (the API checks it again: 400 `tutoring.payout_reference_invalid`). */
export function transferReferenceProblem(text: string): "required" | "tooLong" | "characters" | null {
  const trimmed = text.trim();
  if (trimmed === "") return "required";
  if ([...trimmed].length > TRANSFER_REFERENCE_MAX) return "tooLong";
  return /^[A-Za-z0-9 ._/#:-]+$/.test(trimmed) ? null : "characters";
}

/** The bounds of a payout method's name and sort order (the API's). */
export const METHOD_NAME_MIN = 2;
export const METHOD_NAME_MAX = 80;
export const METHOD_PATTERN_MAX = 200;
export const METHOD_SORT_MAX = 1000;

export interface MethodDraft {
  code: string;
  countryCode: string;
  kind: string;
  name: string;
  accountPattern: string;
  enabled: boolean;
  sortOrder: string;
}

export type MethodProblem = "code" | "country" | "kind" | "name" | "pattern" | "sortOrder";

/** What is wrong with a payout method form, field by field (empty when it can be sent). */
export function methodProblems(draft: MethodDraft): MethodProblem[] {
  const out: MethodProblem[] = [];
  if (!METHOD_CODE.test(draft.code.trim())) out.push("code");
  if (!/^[A-Z]{2}$/.test(draft.countryCode.trim())) out.push("country");
  if (draft.kind !== "BANK" && draft.kind !== "MOBILE_WALLET") out.push("kind");
  const name = [...draft.name.trim()].length;
  if (name < METHOD_NAME_MIN || name > METHOD_NAME_MAX) out.push("name");
  const pattern = draft.accountPattern.trim();
  if (pattern.length > METHOD_PATTERN_MAX) out.push("pattern");
  else if (pattern) {
    try {
      new RegExp(pattern);
    } catch {
      out.push("pattern");
    }
  }
  const sort = draft.sortOrder.trim();
  if (sort !== "" && (!/^\d{1,4}$/.test(sort) || Number(sort) > METHOD_SORT_MAX)) out.push("sortOrder");
  return out;
}

/** A payout method code as the API takes it: upper-case letters, digits and `_`, starting with a letter, 2 to 40 characters. */
export const METHOD_CODE = /^[A-Z][A-Z0-9_]{1,39}$/;
