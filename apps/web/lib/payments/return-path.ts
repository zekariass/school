/**
 * The page a payment provider sends the payer back to (`SCHOOL_PAYMENTS_RETURN_URL`), with or without a language prefix.
 * Pure and import-free, so `proxy.ts` can use it: whatever a provider adds to the address (its own reference, a status) is
 * removed before anything else sees it, because the return page never believes the address and it must not end up in a
 * sign-in link or the browser history.
 */
export const PAYMENT_RETURN_PATH = "/payments/return";

export function isPaymentReturnPath(pathname: string): boolean {
  return /^(\/[a-z]{2,3}(-[A-Za-z]{2,4})?)?\/payments\/return\/?$/.test(pathname);
}
