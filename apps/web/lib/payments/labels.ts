/**
 * Codes the API sends that a person must read as words (browser walk of the marketplace: "Paid with SIMULATED", "CANCELLED_BY_FAMILY").
 * Each helper returns a key of the catalog; a code this list does not know is the neutral `unknown`, never the raw code.
 */
const PROVIDERS = ["SIMULATED", "CHAPA", "ARIFPAY"] as const;
export type KnownProvider = (typeof PROVIDERS)[number] | "unknown";

export function knownProvider(code: string | null | undefined): KnownProvider {
  return (PROVIDERS as readonly string[]).includes(code ?? "") ? (code as KnownProvider) : "unknown";
}

const REFUND_REASONS = [
  "CANCELLED_BY_FAMILY",
  "CANCELLED_BY_TUTOR",
  "CANCELLED_BY_PLATFORM",
  "TUTOR_ABSENT",
  "DISPUTE_UPHELD",
  "BASIS_GONE",
  "LATE_PAYMENT_NOT_OFFERED",
  "LATE_PAYMENT_SLOT_GONE",
  "ENROLMENT_MOVES",
  "SERVICE_FAILURE",
  "SAFETY",
  "PLATFORM_ERROR",
  "GOODWILL",
  "OTHER",
] as const;
export type KnownRefundReason = (typeof REFUND_REASONS)[number] | "unknown";

export function knownRefundReason(code: string | null | undefined): KnownRefundReason {
  return (REFUND_REASONS as readonly string[]).includes(code ?? "") ? (code as KnownRefundReason) : "unknown";
}
