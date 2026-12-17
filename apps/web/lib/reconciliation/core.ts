/**
 * Pure rules of the reconciliation console (M29). The API decides everything (which payment may be reversed, what each owner does, whether
 * a discrepancy can still be decided); these only pick labels, group the API's effect codes per owner and check a typed reference the way
 * the API will, so the form can say so before sending.
 */

export const DISCREPANCY_KINDS = [
  "MISSED_SUCCESS",
  "AMOUNT_MISMATCH",
  "CURRENCY_MISMATCH",
  "REFERENCE_MISMATCH",
  "STATUS_MISMATCH",
  "UNKNOWN_AT_PROVIDER",
] as const;
export type DiscrepancyKind = (typeof DISCREPANCY_KINDS)[number];

export const DISCREPANCY_STATUSES = ["OPEN", "RESOLVED", "IGNORED"] as const;
export type DiscrepancyStatus = (typeof DISCREPANCY_STATUSES)[number];

export const RESOLVE_CODES = ["PROVIDER_CORRECTED", "RETURNED_TO_PAYER", "RECORDED_ELSEWHERE", "OTHER"] as const;
export type ResolveCode = (typeof RESOLVE_CODES)[number];

export const IGNORE_CODES = ["TEST_TRANSACTION", "KNOWN_PROVIDER_ISSUE", "DUPLICATE", "OTHER"] as const;
export type IgnoreCode = (typeof IGNORE_CODES)[number];

export const REVERSAL_REASONS = ["REFUND_OUTSIDE", "CHARGEBACK", "PROVIDER_REVERSED", "OTHER"] as const;
export type ReversalReason = (typeof REVERSAL_REASONS)[number];

export const RUN_STATUSES = ["REQUESTED", "RUNNING", "COMPLETED", "FAILED"] as const;
export type RunStatus = (typeof RUN_STATUSES)[number];

const MISMATCH_KINDS: readonly DiscrepancyKind[] = ["AMOUNT_MISMATCH", "CURRENCY_MISMATCH", "REFERENCE_MISMATCH"];

/**
 * The resolutions offered for a discrepancy: RETURNED_TO_PAYER only for a mismatch kind of a payment held for review (MISMATCH), the only
 * case the API accepts it (a verified payment whose money went back is reversed instead).
 */
export function resolveCodesFor(kind: DiscrepancyKind, paymentVerification: string | undefined): ResolveCode[] {
  return RESOLVE_CODES.filter((code) => code !== "RETURNED_TO_PAYER" || (MISMATCH_KINDS.includes(kind) && paymentVerification === "MISMATCH"));
}

/** Whether to offer "mark payment reversed" (the API checks again and names its reason when it refuses). */
export function mayOfferReversal(payment: { status?: string; verificationStatus?: string } | undefined): boolean {
  return payment?.status === "SUCCEEDED" && payment.verificationStatus === "VERIFIED";
}

const REFERENCE = /^[A-Za-z0-9 ._/#:-]{1,100}$/;

export type ReferenceProblem = "required" | "invalid";

/** The API's rule for a refund, chargeback or return reference (trimmed). */
export function referenceProblem(value: string): ReferenceProblem | null {
  const trimmed = value.trim();
  if (!trimmed) return "required";
  return REFERENCE.test(trimmed) ? null : "invalid";
}

export const OWNERS = ["fees", "billing", "tutoring", "settlements", "other"] as const;
export type Owner = (typeof OWNERS)[number];

/** Which module an effect code of the API belongs to (by its prefix). */
export function ownerOf(effect: string): Owner {
  if (effect.startsWith("FEE_")) return "fees";
  if (effect.startsWith("BILLING_")) return "billing";
  if (effect.startsWith("TUTORING_")) return "tutoring";
  if (effect.startsWith("SCHOOL_SETTLEMENT_")) return "settlements";
  return "other";
}

/** The effects grouped per owner, in a fixed owner order, the API's order inside a group; empty groups left out. */
export function effectsByOwner(effects: readonly string[]): { owner: Owner; effects: string[] }[] {
  return OWNERS.map((owner) => ({ owner, effects: effects.filter((e) => ownerOf(e) === owner) })).filter((g) => g.effects.length > 0);
}

export const KNOWN_EFFECTS = [
  "FEE_ALLOCATIONS_REVERSED",
  "FEE_INVOICE_REOPENED",
  "FEE_RECEIPT_VOIDED",
  "FEE_CREDIT_REVERSED",
  "BILLING_INVOICE_VOIDED",
  "BILLING_PERIOD_TAKEN_BACK",
  "BILLING_SURPLUS_ONLY",
  "TUTORING_ALREADY_REFUNDED",
  "SCHOOL_SETTLEMENT_REVERSED",
] as const;

/** Whether the console has words for an effect code (an unknown one is shown as its code). */
export function isKnownEffect(effect: string): effect is (typeof KNOWN_EFFECTS)[number] {
  return (KNOWN_EFFECTS as readonly string[]).includes(effect);
}

export const KNOWN_PAYABLES = ["SCHOOL_INVOICE", "SCHOOL_INVOICE_INSTALLMENT", "PLATFORM_INVOICE", "TUTORING_BOOKING", "GROUP_ENROLMENT"] as const;

/** The label key of a payable type ("other" for a type the console has no words for). */
export function payableKey(type: string | undefined): (typeof KNOWN_PAYABLES)[number] | "other" {
  return (KNOWN_PAYABLES as readonly string[]).includes(type ?? "") ? (type as (typeof KNOWN_PAYABLES)[number]) : "other";
}

/** A status tone: open needs a person, ignored and resolved are done. */
export function discrepancyTone(status: DiscrepancyStatus): "warn" | "good" | "neutral" {
  return status === "OPEN" ? "warn" : status === "RESOLVED" ? "good" : "neutral";
}
