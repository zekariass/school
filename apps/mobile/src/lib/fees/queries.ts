import { useInfiniteQuery, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { useCallback, useSyncExternalStore } from 'react';

import { getDataSaver } from '@/lib/data-saver/state';
import { scaledInterval } from '@/lib/data-saver/rules';

import { keepPolling, MAX_POLLS, POLL_MS } from './checkout';
import {
  FEES_GC_MS,
  FEES_ROOT,
  balancesKey,
  creditsKey,
  currencyUnitsKey,
  invoiceKey,
  invoicesKey,
  isRefreshableFeesQuery,
  nextFeesPage,
  paymentKey,
  probeKey,
  receiptKey,
  receiptWatchKey,
  receiptsKey,
} from './keys';
import { flattenInvoices, flattenReceipts, isFeatureOff } from './model';
import { currencyUnits } from './money';
import { getPendingPayment, subscribePendingPayment } from './pending';
import { awaitingReceipt, subscribeReceiptWatch, type InvoiceAtStart } from './receipt-watch';
import { fetchBalances, fetchCountries, fetchCredits, fetchInvoice, fetchInvoices, fetchPayment, fetchReceipt, fetchReceipts } from './requests';
import type { InvoicePage, ReceiptPage } from './types';

/**
 * Everything here is memory-only: the keys sit under `fees`, which `isPersistableFeesQuery` keeps out of the persisted cache,
 * and a page that nobody uses is dropped after three minutes. `networkMode: 'online'` pauses a query while the phone is offline,
 * so a screen opened without a connection has nothing to show and says that it needs one (it never falls back to an old copy:
 * there is none).
 */
const MEMORY = { gcTime: FEES_GC_MS, networkMode: 'online' } as const;

/** What each child owes (open invoices only). An empty list while the feature is off or the link carries no fee access. */
export function useBalances(enabled = true) {
  return useQuery({
    queryKey: balancesKey,
    enabled,
    queryFn: fetchBalances,
    staleTime: 60_000,
    retry: (count, error) => !isFeatureOff(error) && count < 2,
    ...MEMORY,
  });
}

/** The credit held for the caller's children (all, or one). An empty list while there is none, or the feature is off. */
export function useCredits(studentId: string | null) {
  return useQuery({
    queryKey: creditsKey(studentId),
    queryFn: () => fetchCredits(studentId),
    staleTime: 30_000,
    retry: (count, error) => !isFeatureOff(error) && count < 2,
    ...MEMORY,
  });
}

/** The invoices of the caller's children, newest first, optionally of one child. */
export function useInvoices(studentId: string | null) {
  const query = useInfiniteQuery({
    queryKey: invoicesKey(studentId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: InvoicePage, all) => nextFeesPage(last, all.length),
    queryFn: ({ pageParam }) => fetchInvoices(studentId, pageParam),
    staleTime: 30_000,
    retry: (count, error) => !isFeatureOff(error) && count < 2,
    ...MEMORY,
  });
  return { query, invoices: flattenInvoices(query.data?.pages) };
}

export function useInvoice(invoiceId: string | undefined) {
  return useQuery({
    queryKey: invoiceKey(invoiceId ?? ''),
    enabled: !!invoiceId,
    queryFn: () => fetchInvoice(invoiceId!),
    staleTime: 15_000,
    ...MEMORY,
  });
}

export function useReceipts(studentId: string | null) {
  const query = useInfiniteQuery({
    queryKey: receiptsKey(studentId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: ReceiptPage, all) => nextFeesPage(last, all.length),
    queryFn: ({ pageParam }) => fetchReceipts(studentId, pageParam),
    staleTime: 30_000,
    retry: (count, error) => !isFeatureOff(error) && count < 2,
    ...MEMORY,
  });
  return { query, receipts: flattenReceipts(query.data?.pages) };
}

export function useReceipt(receiptId: string | undefined) {
  return useQuery({
    queryKey: receiptKey(receiptId ?? ''),
    enabled: !!receiptId,
    queryFn: () => fetchReceipt(receiptId!),
    staleTime: 60_000,
    ...MEMORY,
  });
}

/**
 * Whether a child (or any child) has an invoice at all: one read of the smallest page. The entry points (the child's tile) show
 * only after it answered yes, so a school that has not turned fees on, or a link without fee access, shows nothing.
 */
export function useHasFees(studentId: string | null, enabled = true): boolean {
  const query = useQuery({
    queryKey: probeKey(studentId),
    enabled,
    queryFn: async () => (await fetchInvoices(studentId, undefined, 1)).items.length > 0,
    staleTime: 5 * 60_000,
    retry: false,
    ...MEMORY,
  });
  return query.data === true;
}

/**
 * The payment as the server stores it, read again every few seconds while it is still open (the server asks the provider by
 * itself in the background), a bounded number of times and at half the speed with the data saver on.
 */
export function useStoredPayment(paymentId: string | undefined, enabled: boolean) {
  return useQuery({
    queryKey: paymentKey(paymentId ?? ''),
    enabled: enabled && !!paymentId,
    queryFn: () => fetchPayment(paymentId!),
    retry: false,
    refetchInterval: (query) =>
      keepPolling(query.state.data, query.state.dataUpdateCount, query.state.errorUpdateCount) ? scaledInterval(POLL_MS, getDataSaver()) : false,
    gcTime: 0,
    networkMode: 'online',
  });
}

/** The payment the app started and has not seen settled (two ids, memory only). */
export function usePendingPayment() {
  return useSyncExternalStore(subscribePendingPayment, getPendingPayment, () => null);
}

/** The marker "paid, receipt on its way" of an invoice, if it has one. */
export function useAwaitingReceipt(invoiceId: string): InvoiceAtStart | null {
  return useSyncExternalStore(
    subscribeReceiptWatch,
    () => awaitingReceipt(invoiceId),
    () => null,
  );
}

/** The child's newest receipts, read every few seconds (a bounded number of times) while an invoice waits for one. */
export function useWatchedReceipts(studentId: string, enabled: boolean) {
  return useQuery({
    queryKey: receiptWatchKey(studentId),
    enabled,
    queryFn: async () => (await fetchReceipts(studentId, undefined, 5)).items,
    retry: false,
    refetchOnMount: 'always',
    refetchInterval: (query) => (query.state.dataUpdateCount + query.state.errorUpdateCount < MAX_POLLS ? scaledInterval(POLL_MS, getDataSaver()) : false),
    ...MEMORY,
  });
}

/**
 * The decimals of each currency as the platform lists them. Public reference data that changes with a release at most; until it is
 * there (or for a code it does not list) the runtime's own knowledge of the code is used.
 */
export function useCurrencyUnits(): Record<string, number> | undefined {
  const query = useQuery({
    queryKey: currencyUnitsKey,
    queryFn: async () => currencyUnits(await fetchCountries()),
    staleTime: 24 * 60 * 60_000,
    retry: 1,
  });
  return query.data;
}

/**
 * After a payment settled or a receipt was issued: every list and page starts again from the server. The payment's own status
 * and confirmation are left alone (`isRefreshableFeesQuery`).
 */
export function refreshFees(client: QueryClient): Promise<void> {
  return client.invalidateQueries({ queryKey: [FEES_ROOT], predicate: (query) => isRefreshableFeesQuery(query.queryKey) });
}

/** `refreshFees` for a screen (a stable function: it is safe in an effect's dependencies). */
export function useRefreshFees(): () => Promise<void> {
  const client = useQueryClient();
  return useCallback(() => refreshFees(client), [client]);
}
