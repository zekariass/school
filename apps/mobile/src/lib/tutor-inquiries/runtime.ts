import type { QueryClient } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';

import { ApiRequestError } from '@/lib/api-error';
import type { Doorbell } from '@/lib/messaging/doorbell';
import { MessageOutbox, type OutboxEntry } from '@/lib/messaging/outbox';
import { queryClient } from '@/lib/query/query-client';

import { INQUIRY_PREFIX, LIST_PREFIX, MESSAGES_PREFIX, TUTOR_INQUIRIES_ROOT, inquiryKey, messagesKey } from './keys';
import { clearUnread, mergeLatest, upsertMessage, type MessageData } from './pages';
import { fetchMessages, markRead, outboxTransport } from './requests';
import type { InquiryPage, InquiryView, SendResult } from './types';

/**
 * The device wiring of the tutor inquiries: the one memory-only outbox and what happens to the caches when the doorbell rings.
 * Nothing here is persisted. `clearTutorInquiryMemory()` runs at sign-out and when the session ends.
 *
 * The outbox is the messaging's own class: an entry's `conversationId` field holds the INQUIRY id here (the API's send endpoint
 * is `/tutor-inquiries/{inquiryId}/messages`), which keeps the order per inquiry. Photos, replies and schedules do not exist in a
 * tutor inquiry, so an entry never has any.
 */

export const outbox = new MessageOutbox<SendResult>({
  transport: { send: outboxTransport },
  now: () => Date.now(),
  scheduler: { set: (fn, ms) => setTimeout(fn, ms), clear: (handle) => clearTimeout(handle as ReturnType<typeof setTimeout>) },
  onSent: (entry, result) => {
    // The accepted message replaces the "sending" bubble in one step (no gap, no duplicate), then the lists catch up.
    queryClient.setQueryData<MessageData>(messagesKey(entry.conversationId), (current) => (current ? upsertMessage(current, result.message) : undefined));
    void queryClient.invalidateQueries({ queryKey: LIST_PREFIX });
    void queryClient.invalidateQueries({ queryKey: inquiryKey(entry.conversationId) });
  },
});

/** The person has the inquiry open and up to date: tell the API (idempotent) and drop the unread count at once. */
export async function markInquiryRead(client: QueryClient, inquiryId: string): Promise<void> {
  client.setQueriesData<{ pages: InquiryPage[]; pageParams: unknown[] }>({ queryKey: LIST_PREFIX }, (data) => clearUnread(data, inquiryId));
  try {
    await markRead(inquiryId);
  } catch {
    // the next open tries again
  }
}

/** The outbox entries (all inquiries), re-read when something changes. */
export function useOutboxEntries(): readonly OutboxEntry[] {
  return useSyncExternalStore(outbox.subscribe, outbox.getSnapshot, outbox.getSnapshot);
}

/** Sign-out and end of the session: unsent messages, every cached page, everything about the inquiries is gone from memory. */
export function clearTutorInquiryMemory(client: QueryClient = queryClient): void {
  outbox.clear();
  void client.cancelQueries({ queryKey: [TUTOR_INQUIRIES_ROOT] });
  client.removeQueries({ queryKey: [TUTOR_INQUIRIES_ROOT] });
}

/** Drops everything cached of one inquiry (access lost): the open screen then finds nothing and shows "not available". */
export function forgetInquiry(client: QueryClient, inquiryId: string): void {
  client.removeQueries({ queryKey: messagesKey(inquiryId) });
  void client.invalidateQueries({ queryKey: inquiryKey(inquiryId) });
  void client.invalidateQueries({ queryKey: LIST_PREFIX });
}

/** Fetches the newest page of one inquiry and folds it into the cache (a doorbell, polling, the return to the foreground). */
export async function refreshLatest(client: QueryClient, inquiryId: string): Promise<void> {
  try {
    const fresh = await fetchMessages(inquiryId);
    client.setQueryData<MessageData>(messagesKey(inquiryId), (current) => (current ? mergeLatest(current, fresh) : undefined));
  } catch (error) {
    if (error instanceof ApiRequestError && (error.status === 403 || error.status === 404)) forgetInquiry(client, inquiryId);
  }
}

function anythingCached(client: QueryClient): boolean {
  return client.getQueryCache().findAll({ queryKey: [TUTOR_INQUIRIES_ROOT] }).length > 0;
}

/**
 * A doorbell rang (ids only, and it names the CONVERSATION): when the person has looked at the tutor inquiries in this session,
 * the lists refetch and an inquiry whose conversation it names refreshes through the API, which applies every rule again. A person
 * who has not opened them does nothing here: the push and the notification list carry the news. A 403 or 404 means the access was
 * lost meanwhile: what was cached of that inquiry is dropped.
 */
export function handleInquiryDoorbell(client: QueryClient, event: Doorbell): void {
  if (!anythingCached(client)) return;
  void client.invalidateQueries({ queryKey: LIST_PREFIX });
  for (const query of client.getQueryCache().findAll({ queryKey: INQUIRY_PREFIX })) {
    const view = query.state.data as InquiryView | undefined;
    if (view?.summary.conversationId !== event.conversationId) continue;
    const inquiryId = view.summary.id;
    void client.invalidateQueries({ queryKey: inquiryKey(inquiryId) });
    if (client.getQueryData<MessageData>(messagesKey(inquiryId))) void refreshLatest(client, inquiryId);
  }
}

/** After the socket (re)connected: whatever was missed. Open inquiries fold in their newest page; the lists refetch. */
export function catchUpInquiriesAfterReconnect(client: QueryClient): void {
  if (!anythingCached(client)) return;
  void client.invalidateQueries({ queryKey: LIST_PREFIX });
  void client.invalidateQueries({ queryKey: INQUIRY_PREFIX });
  for (const query of client.getQueryCache().findAll({ queryKey: MESSAGES_PREFIX })) {
    const inquiryId = query.queryKey[2];
    if (typeof inquiryId === 'string' && query.getObserversCount() > 0) void refreshLatest(client, inquiryId);
  }
  outbox.kick();
}
