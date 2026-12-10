/**
 * Message list merging for one inquiry. The pages are cached as TanStack infinite data (`pages` newest first, each page newest
 * first). The answer of a send puts the stored message in place at once (`upsertMessage`); a poll or a doorbell folds a freshly
 * fetched first page in (`mergeLatest`). Pure: no React, no clock.
 */

import type { OutboxEntry } from '@/lib/messaging/outbox';

import type { InquiryMessage, InquiryMessagePage, InquirySummary } from './types';

export interface MessageData {
  pages: InquiryMessagePage[];
  pageParams: unknown[];
}

/** Newest first: later `sentAt` first; ties by id (ids are time-ordered UUIDs). */
export function compareNewestFirst(a: Pick<InquiryMessage, 'id' | 'sentAt'>, b: Pick<InquiryMessage, 'id' | 'sentAt'>): number {
  const ta = Date.parse(a.sentAt);
  const tb = Date.parse(b.sentAt);
  if (ta !== tb) return tb - ta;
  return a.id < b.id ? 1 : a.id > b.id ? -1 : 0;
}

/** Every message of the loaded pages, newest first, each id once (the first occurrence wins). */
export function flattenMessages(data: MessageData | undefined): InquiryMessage[] {
  if (!data) return [];
  const seen = new Set<string>();
  const out: InquiryMessage[] = [];
  for (const page of data.pages) {
    for (const item of page.items) {
      if (seen.has(item.id)) continue;
      seen.add(item.id);
      out.push(item);
    }
  }
  return out;
}

function insertSorted(items: InquiryMessage[], message: InquiryMessage): InquiryMessage[] {
  const next = [...items];
  const index = next.findIndex((existing) => compareNewestFirst(message, existing) < 0);
  if (index === -1) next.push(message);
  else next.splice(index, 0, message);
  return next;
}

/** Puts one message (the answer of a send) into the cache: replaces it where it already is, otherwise inserts it into the newest page. Idempotent. */
export function upsertMessage(data: MessageData | undefined, message: InquiryMessage): MessageData {
  if (!data || data.pages.length === 0) return { pages: [{ items: [message] }], pageParams: [undefined] };
  let replaced = false;
  const pages = data.pages.map((page) => {
    if (!page.items.some((item) => item.id === message.id)) return page;
    replaced = true;
    return { ...page, items: page.items.map((item) => (item.id === message.id ? message : item)) };
  });
  if (replaced) return { ...data, pages };
  const [first, ...rest] = pages;
  return { ...data, pages: [{ ...first!, items: insertSorted(first!.items, message) }, ...rest] };
}

/**
 * Folds a freshly fetched newest page into what is cached. The fresh page is authoritative for its range; when nothing overlaps
 * more than a page arrived meanwhile, so the cache restarts from the fresh page (older ones load again as the person scrolls up).
 */
export function mergeLatest(data: MessageData | undefined, fresh: InquiryMessagePage): MessageData {
  if (!data || data.pages.length === 0) return { pages: [fresh], pageParams: [undefined] };
  const [first, ...rest] = data.pages;
  const known = new Set(first!.items.map((item) => item.id));
  const overlaps = fresh.items.some((item) => known.has(item.id)) || fresh.items.length === 0;
  if (!overlaps) return { pages: [fresh], pageParams: [undefined] };
  const freshIds = new Set(fresh.items.map((item) => item.id));
  const oldest = fresh.items[fresh.items.length - 1];
  const kept = first!.items.filter((item) => !freshIds.has(item.id) && (!oldest || compareNewestFirst(item, oldest) > 0));
  const items = [...fresh.items, ...kept].sort(compareNewestFirst);
  const firstOldest = first!.items[first!.items.length - 1];
  const freshReachesFurther = !firstOldest || (oldest !== undefined && compareNewestFirst(oldest, firstOldest) > 0);
  const nextCursor = freshReachesFurther ? fresh.nextCursor : first!.nextCursor;
  const merged: InquiryMessagePage = { items, ...(nextCursor ? { nextCursor } : {}) };
  return { pages: [merged, ...(freshReachesFurther ? [] : rest)], pageParams: freshReachesFurther ? [undefined] : data.pageParams };
}

/** The list pages with one inquiry's unread count set to 0 (after the person read it: the badge drops before the refetch answers). */
export function clearUnread(
  data: { pages: { items: InquirySummary[] }[]; pageParams: unknown[] } | undefined,
  inquiryId: string,
): typeof data {
  if (!data) return data;
  let touched = false;
  const pages = data.pages.map((page) => {
    if (!page.items.some((item) => item.id === inquiryId && item.unread !== 0)) return page;
    touched = true;
    return { ...page, items: page.items.map((item) => (item.id === inquiryId ? { ...item, unread: 0 } : item)) };
  });
  return touched ? { ...data, pages } : data;
}

/** The messages that are new in `next` and written by the other side (for the screen reader's "new message" announcement). */
export function incomingFromOthers(previous: readonly Pick<InquiryMessage, 'id'>[], next: readonly InquiryMessage[]): InquiryMessage[] {
  const known = new Set(previous.map((message) => message.id));
  return next.filter((message) => !known.has(message.id) && !message.mine);
}

export type TimelineItem = { kind: 'message'; key: string; message: InquiryMessage } | { kind: 'pending'; key: string; entry: OutboxEntry };

/**
 * What the (inverted) list shows, newest first: the messages that have not reached the server yet (the outbox, newest first), then
 * the stored ones. A pending message is always the newest: it was written after everything the server has.
 */
export function buildTimeline(stored: readonly InquiryMessage[], pending: readonly OutboxEntry[]): TimelineItem[] {
  const unsent = [...pending].sort((a, b) => b.seq - a.seq).map((entry): TimelineItem => ({ kind: 'pending', key: `pending-${entry.clientMessageId}`, entry }));
  return [...unsent, ...stored.map((message): TimelineItem => ({ kind: 'message', key: message.id, message }))];
}
