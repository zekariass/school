/**
 * How the return page knows which payment to ask the server about. A provider sends every payer back to one configured
 * address (`SCHOOL_PAYMENTS_RETURN_URL`), and nothing in that address is read or trusted, so the tab remembers the payment
 * it started before leaving.
 *
 * Exactly two random ids (the payment and its invoice), plus the word `tutor` when the invoice is a tutor's listing
 * subscription (M27c: the return page then leads back to the tutor's area, not to the family fees), in `sessionStorage`: this tab only, gone when the tab closes and at
 * sign-out. Never an amount, a name, a reference or a checkout link. Losing it is harmless: the server settles the payment
 * by itself and the invoice shows the result.
 *
 * This is the only file of the payment and fee screens that may touch browser storage (a test enforces it).
 */
export const RETURN_MEMORY_KEY = "school.payment.return";

/**
 * Whose payment it was: a school's fee invoice (a guardian pays), the platform's invoice for a tutor's listing (M27c) or a held
 * tutoring lesson (M46: `invoiceId` is then the booking's id and the return page leads back to that lesson) or a held group-class
 * enrolment (M47: `invoiceId` is the enrolment's id) or a school's plan invoice to the platform (M31: the return page leads back to
 * the workspace, whose plan page shows the receipt).
 */
export type ReturnKind = "fees" | "tutor" | "lesson" | "group" | "school";


export interface RememberedPayment {
  paymentId: string;
  invoiceId: string;
  kind: ReturnKind;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The stored text as two ids (and the word `tutor` for a tutor's invoice), or null for anything else. */
export function parseRemembered(raw: string | null): RememberedPayment | null {
  if (!raw) return null;
  const [paymentId, invoiceId, kind, ...rest] = raw.split("|");
  if (!paymentId || !invoiceId || rest.length > 0 || !UUID.test(paymentId) || !UUID.test(invoiceId)) return null;
  if (kind !== undefined && kind !== "tutor" && kind !== "lesson" && kind !== "group" && kind !== "school") return null;
  return { paymentId, invoiceId, kind: kind === "tutor" ? "tutor" : kind === "lesson" ? "lesson" : kind === "group" ? "group" : kind === "school" ? "school" : "fees" };
}

export function rememberPayment({ paymentId, invoiceId, kind = "fees" }: Omit<RememberedPayment, "kind"> & { kind?: ReturnKind }): void {
  if (!UUID.test(paymentId) || !UUID.test(invoiceId)) return;
  try {
    window.sessionStorage.setItem(RETURN_MEMORY_KEY, kind === "fees" ? `${paymentId}|${invoiceId}` : `${paymentId}|${invoiceId}|${kind}`);
  } catch {
    // Storage unavailable (private mode): the return page then points to the invoices.
  }
}

/** The raw stored value (a stable primitive for `useSyncExternalStore`). */
export function readRememberedRaw(): string | null {
  try {
    return window.sessionStorage.getItem(RETURN_MEMORY_KEY);
  } catch {
    return null;
  }
}

export function forgetPayment(): void {
  try {
    window.sessionStorage.removeItem(RETURN_MEMORY_KEY);
  } catch {
    // nothing was stored
  }
}
