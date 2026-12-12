import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { TUTORING_GC_MS } from '@/lib/tutoring/keys';

import { PAYOUT_STALE_MS, nextPayoutPage, pyk } from './keys';
import { fetchPayoutAccounts, fetchPayoutMethods, fetchPayoutTerms, fetchPayouts } from './requests';
import { termsOf } from './rules';
import type { PayoutPage } from './types';

/** Memory only and short-lived (`isPersistableTutoringQuery` keeps the root out of the persisted cache). */
const MEMORY = { gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false, refetchOnWindowFocus: false } as const;

export const usePayoutMethods = (enabled: boolean) => useQuery({ queryKey: pyk.methods, queryFn: fetchPayoutMethods, enabled, ...MEMORY, staleTime: 60_000 });

export const usePayoutAccounts = () => useQuery({ queryKey: pyk.accounts, queryFn: fetchPayoutAccounts, ...MEMORY, staleTime: PAYOUT_STALE_MS });

/** What may be asked for now: read again whenever the screen opens (the figure moves with refunds and releases). */
export const usePayoutTerms = () => useQuery({ queryKey: pyk.terms, queryFn: fetchPayoutTerms, select: termsOf, ...MEMORY, staleTime: 0 });

export const usePayoutRequests = () =>
  useInfiniteQuery({
    queryKey: pyk.requests,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: PayoutPage, all) => nextPayoutPage(last, all.length),
    queryFn: ({ pageParam }) => fetchPayouts(pageParam),
    ...MEMORY,
    staleTime: PAYOUT_STALE_MS,
  });
