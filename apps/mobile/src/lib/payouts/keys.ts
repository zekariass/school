import { TUTORING_ROOT } from '@/lib/tutoring/keys';

/**
 * Query keys of the tutor's payout screens (M49p). They live under the memory-only `tutoring` root: amounts, bank names and
 * masked numbers are the tutor's money, so none of it is written to the phone (`isPersistableTutoringQuery`) and
 * `clearTutoringMemory` removes it at sign-out. **A key never holds what the person typed**, and the typed account number is
 * never a query at all (see `send.ts`).
 */
export const PAYOUTS_ROOT = 'payouts';

export const pyk = {
  root: [TUTORING_ROOT, PAYOUTS_ROOT] as const,
  methods: [TUTORING_ROOT, PAYOUTS_ROOT, 'methods'] as const,
  accounts: [TUTORING_ROOT, PAYOUTS_ROOT, 'accounts'] as const,
  terms: [TUTORING_ROOT, PAYOUTS_ROOT, 'terms'] as const,
  requests: [TUTORING_ROOT, PAYOUTS_ROOT, 'requests'] as const,
};

/** A page of requests, and the most pages read on a phone. */
export const PAYOUT_PAGE = 20;
export const PAYOUT_MAX_PAGES = 10;
export const PAYOUT_STALE_MS = 15_000;

export function nextPayoutPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= PAYOUT_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
