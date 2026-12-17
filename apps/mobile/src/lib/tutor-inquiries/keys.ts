/**
 * Query keys of the tutor inquiries (M27c). Everything under this root is memory-only: the people, the subjects and the words of a
 * conversation between a family and a tutor describe a child, so none of it may be written to TanStack's persisted cache (SQLite).
 * Nothing about an inquiry is ever in a route but its id.
 */

export const TUTOR_INQUIRIES_ROOT = 'tutorInquiries';

export const capabilitiesKey = [TUTOR_INQUIRIES_ROOT, 'capabilities'] as const;
export const LIST_PREFIX = [TUTOR_INQUIRIES_ROOT, 'list'] as const;
export const listKey = [TUTOR_INQUIRIES_ROOT, 'list', 'mine'] as const;
export const inquiryKey = (inquiryId: string) => [TUTOR_INQUIRIES_ROOT, 'inquiry', inquiryId] as const;
export const INQUIRY_PREFIX = [TUTOR_INQUIRIES_ROOT, 'inquiry'] as const;
export const messagesKey = (inquiryId: string) => [TUTOR_INQUIRIES_ROOT, 'messages', inquiryId] as const;
export const MESSAGES_PREFIX = [TUTOR_INQUIRIES_ROOT, 'messages'] as const;
export const blocksKey = [TUTOR_INQUIRIES_ROOT, 'blocks'] as const;

/** Nothing about the tutor inquiries is persisted: the pages live in memory and are dropped at sign-out. */
export function isPersistableTutorInquiryQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== TUTOR_INQUIRIES_ROOT;
}

/** How long an unused page stays in memory (the app default is a day; a conversation is not kept that long). */
export const INQUIRY_GC_MS = 3 * 60_000;
export const INQUIRY_STALE_MS = 15_000;
export const INQUIRY_PAGE_SIZE = 25;
/** Pages kept per list: older entries need a scroll again (bounded memory on cheap phones). */
export const INQUIRY_MAX_PAGES = 6;

/** The cursor of the next page, or `undefined` at the end or at the bound. */
export function nextInquiryPage(last: { nextCursor?: string | undefined }, pagesLoaded: number): string | undefined {
  if (pagesLoaded >= INQUIRY_MAX_PAGES) return undefined;
  return last.nextCursor || undefined;
}
