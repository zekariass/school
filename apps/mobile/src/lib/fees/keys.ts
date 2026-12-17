/**
 * Query keys of the fees (M31b mobile). Everything under this root is memory-only: what a child's school billed, what the
 * family paid and the receipts are children's family finances, so nothing is written to TanStack's persisted cache (SQLite).
 */

export const FEES_ROOT = 'fees';

export const balancesKey = [FEES_ROOT, 'balances'] as const;
export const invoicesKey = (studentId: string | null) => [FEES_ROOT, 'invoices', studentId ?? 'all'] as const;
export const invoiceKey = (invoiceId: string) => [FEES_ROOT, 'invoice', invoiceId] as const;
export const receiptsKey = (studentId: string | null) => [FEES_ROOT, 'receipts', studentId ?? 'all'] as const;
export const receiptKey = (receiptId: string) => [FEES_ROOT, 'receipt', receiptId] as const;
/** The credit held for a child (or every child) and its movements. */
export const creditsKey = (studentId: string | null) => [FEES_ROOT, 'credits', studentId ?? 'all'] as const;
/** One cheap read: does this child (or any child) have an invoice at all? Entry points show only after it answered yes. */
export const probeKey = (studentId: string | null) => [FEES_ROOT, 'probe', studentId ?? 'any'] as const;
/** The payment as the server stores it (no provider call). */
export const paymentKey = (paymentId: string) => [FEES_ROOT, 'payment', paymentId] as const;
/** The server asking the provider about a payment (a call with an effect and a rate limit, not an ordinary read). */
export const confirmKey = (paymentId: string) => [FEES_ROOT, 'confirm', paymentId] as const;

/** The newest receipts of a child, read while an invoice waits for its receipt. */
export const receiptWatchKey = (studentId: string) => [FEES_ROOT, 'receipt-watch', studentId] as const;
/** The decimals of the currencies: public reference data, not part of the private root. */
export const currencyUnitsKey = ['reference', 'currency-units'] as const;

/**
 * Whether a query of the root may be refreshed with the lists and pages. The two payment queries may not: a "refresh the fees"
 * that reached them would ask the provider again (and, run from the status screen that caused it, again and again).
 */
export function isRefreshableFeesQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] === FEES_ROOT && queryKey[1] !== 'payment' && queryKey[1] !== 'confirm';
}

/**
 * Nothing of the fees is persisted: the app asks the server every time and, opened without a connection, the screens say that
 * they need one. The sign-out clears the whole query cache.
 */
export function isPersistableFeesQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== FEES_ROOT;
}

/** How long an unused page stays in memory (the app default is a day). */
export const FEES_GC_MS = 3 * 60_000;

/** Rows per page, and pages kept per list (bounded memory on cheap phones). */
export const FEES_PAGE_SIZE = 20;
export const FEES_MAX_PAGES = 5;

/** The cursor of the next page, or `undefined` at the end or at the bound. */
export function nextFeesPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= FEES_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
