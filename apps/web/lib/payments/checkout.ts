import type { components } from "@school/api-client";

export type Payment = components["schemas"]["PaymentView"];

/** The two things a guardian can pay: an invoice, or one instalment of it. */
export type FeePayableType = "SCHOOL_INVOICE" | "SCHOOL_INVOICE_INSTALLMENT";

/** What the payment core is asked to charge: a school's fee invoice (or instalment), the platform's invoice to a tutor (M27c) or a held tutoring lesson (M46) or a held group-class enrolment (M47). */
export type PayableType = FeePayableType | "PLATFORM_INVOICE" | "TUTORING_BOOKING" | "GROUP_ENROLMENT";

export interface Payable {
  payableType: PayableType;
  payableId: string;
}

/**
 * The only address the browser is ever sent to: the `https` checkout link the API returned. Anything else (another scheme,
 * credentials in the address, a relative path, no link) is no address at all.
 */
export function safeCheckoutUrl(value: string | null | undefined): string | null {
  if (!value) return null;
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }
  if (url.protocol !== "https:" || url.username !== "" || url.password !== "" || url.hostname === "") return null;
  return url.href;
}

export type Outcome = "succeeded" | "pending" | "review" | "failed" | "cancelled" | "reversed";

/**
 * What a payment is, from what the API stored and nothing else. `succeeded` only for SUCCEEDED that needs no review; a
 * status this screen does not know is `pending`, never success.
 */
export function outcomeOf(payment: Pick<Payment, "status" | "needsReview">): Outcome {
  if (payment.status === "REVERSED") return "reversed";
  if (payment.needsReview) return "review";
  if (payment.status === "SUCCEEDED") return "succeeded";
  if (payment.status === "FAILED") return "failed";
  if (payment.status === "CANCELLED") return "cancelled";
  return "pending";
}

export type AfterStart =
  | { kind: "redirect"; url: string }
  /** An open attempt whose link cannot be used (not https). */
  | { kind: "unsafe" }
  /** Nothing to open: show what the payment is and let the payer check it. */
  | { kind: "check"; outcome: Outcome };

/** What to do with the answer of "start paying". */
export function afterStart(payment: Pick<Payment, "status" | "needsReview" | "checkoutUrl">): AfterStart {
  const outcome = outcomeOf(payment);
  if (outcome !== "pending" || !payment.checkoutUrl) return { kind: "check", outcome };
  const url = safeCheckoutUrl(payment.checkoutUrl);
  return url ? { kind: "redirect", url } : { kind: "unsafe" };
}
