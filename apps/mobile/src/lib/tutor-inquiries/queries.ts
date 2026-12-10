import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { AppState } from 'react-native';

import { scaledInterval } from '@/lib/data-saver/rules';
import { getDataSaver } from '@/lib/data-saver/state';
import { pollIntervalMs } from '@/lib/messaging/doorbell';
import { useLive, useMessagingEnabled } from '@/lib/messaging/queries';

import {
  INQUIRY_GC_MS,
  INQUIRY_STALE_MS,
  blocksKey,
  capabilitiesKey,
  inquiryKey,
  listKey,
  messagesKey,
  nextInquiryPage,
} from './keys';
import { flattenMessages, type MessageData } from './pages';
import { fetchBlocks, fetchCapabilities, fetchInquiries, fetchInquiry, fetchMessages } from './requests';
import { refreshLatest } from './runtime';
import type { InquiryMessagePage, InquiryPage, InquirySummary } from './types';

/**
 * Everything here is memory-only: the keys sit under `tutorInquiries`, which `isPersistableTutorInquiryQuery` keeps out of the
 * persisted cache, and a page nobody uses is dropped after three minutes. While the realtime socket is down the screens poll
 * (slower with the data saver on). The API limits the first-message and message calls per person: nothing here repeats a write.
 */

const MEMORY = { gcTime: INQUIRY_GC_MS, networkMode: 'online' } as const;

/** Whether the caller may contact tutors and the family notice to show first; a 404 (a child account) is an answer, not retried. */
export function useInquiryCapabilities(enabled = true) {
  const signedIn = useMessagingEnabled();
  return useQuery({ queryKey: capabilitiesKey, queryFn: fetchCapabilities, enabled: enabled && signedIn, staleTime: 60_000, retry: false, ...MEMORY });
}

/** The caller's inquiries, newest activity first, as the adult who asked and as the tutor who was asked. */
export function useInquiries(enabled = true) {
  const signedIn = useMessagingEnabled();
  const live = useLive();
  const query = useInfiniteQuery({
    queryKey: listKey,
    enabled: enabled && signedIn,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: InquiryPage, all) => nextInquiryPage(last, all.length),
    queryFn: ({ pageParam }) => fetchInquiries(pageParam),
    staleTime: INQUIRY_STALE_MS,
    retry: false,
    refetchInterval: () => scaledInterval(pollIntervalMs(live, 'inbox'), getDataSaver()),
    ...MEMORY,
  });
  const items: InquirySummary[] = (query.data?.pages ?? []).flatMap((page) => page.items);
  return { query, items };
}

export function useInquiry(inquiryId: string | undefined) {
  const signedIn = useMessagingEnabled();
  const live = useLive();
  return useQuery({
    queryKey: inquiryKey(inquiryId ?? ''),
    enabled: !!inquiryId && signedIn,
    queryFn: () => fetchInquiry(inquiryId!),
    staleTime: INQUIRY_STALE_MS,
    retry: false,
    refetchInterval: () => scaledInterval(pollIntervalMs(live, 'conversation'), getDataSaver()),
    ...MEMORY,
  });
}

/** The messages of an inquiry, newest first; older pages load as the person scrolls up (at most `MAX_MESSAGE_PAGES` stay in memory). */
export function useInquiryMessages(inquiryId: string | undefined) {
  const signedIn = useMessagingEnabled();
  const query = useInfiniteQuery({
    queryKey: messagesKey(inquiryId ?? ''),
    enabled: !!inquiryId && signedIn,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: InquiryMessagePage, all) => (last.nextCursor && all.length < MAX_MESSAGE_PAGES ? last.nextCursor : undefined),
    queryFn: ({ pageParam }) => fetchMessages(inquiryId!, pageParam),
    // The doorbell and the polling keep it current; a re-focus should not refetch every page.
    staleTime: 60_000,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    ...MEMORY,
  });
  const messages = flattenMessages(query.data as MessageData | undefined);
  return { query, messages };
}

/** Pages of 30 messages kept per inquiry: 600 messages, then older ones need leaving and coming back. */
export const MAX_MESSAGE_PAGES = 20;

/**
 * While the socket is down, asks for the newest page of the open inquiry every few seconds and folds it in; also once when the
 * app returns to the foreground. (With the socket up the doorbell does this by conversation id.)
 */
export function useInquiryPolling(inquiryId: string | undefined): void {
  const client = useQueryClient();
  const live = useLive();
  useEffect(() => {
    if (!inquiryId) return;
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') void refreshLatest(client, inquiryId);
    });
    const interval = scaledInterval(pollIntervalMs(live, 'conversation'), getDataSaver());
    const timer = interval === false ? null : setInterval(() => void refreshLatest(client, inquiryId), interval);
    return () => {
      subscription.remove();
      if (timer) clearInterval(timer);
    };
  }, [client, inquiryId, live]);
}

/** The blocks the caller made (the other person by role label only). */
export function useInquiryBlocks() {
  const signedIn = useMessagingEnabled();
  return useQuery({ queryKey: blocksKey, enabled: signedIn, queryFn: fetchBlocks, staleTime: INQUIRY_STALE_MS, retry: false, ...MEMORY });
}
