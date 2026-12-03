/**
 * How the return page knows which payment to ask the server about. A provider sends every payer back to one configured
 * address (`SCHOOL_PAYMENTS_RETURN_URL`), and nothing in that address is read or trusted, so the tab remembers the payment
 * it started before leaving.
 *
 * Exactly two random ids (the payment and its invoice) in `sessionStorage`: this tab only, gone when the tab closes and at
 * sign-out. Never an amount, a name, a reference or a checkout link. Losing it is harmless: the server settles the payment
 * by itself and the invoice shows the result.
 *
 * This is the only file of the payment and fee screens that may touch browser storage (a test enforces it).
 */
export const RETURN_MEMORY_KEY = "school.payment.return";

export interface RememberedPayment {
  paymentId: string;
  invoiceId: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** The stored text as two ids, or null for anything else. */
export function parseRemembered(raw: string | null): RememberedPayment | null {
  if (!raw) return null;
  const [paymentId, invoiceId, ...rest] = raw.split("|");
  if (!paymentId || !invoiceId || rest.length > 0 || !UUID.test(paymentId) || !UUID.test(invoiceId)) return null;
  return { paymentId, invoiceId };
}

export function rememberPayment({ paymentId, invoiceId }: RememberedPayment): void {
  if (!UUID.test(paymentId) || !UUID.test(invoiceId)) return;
  try {
    window.sessionStorage.setItem(RETURN_MEMORY_KEY, `${paymentId}|${invoiceId}`);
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
