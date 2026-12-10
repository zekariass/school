/**
 * Query keys of the tutor inquiries. They sit under the `messaging` root so that a reconnect or a tab that comes back
 * (which refetch everything messaging) and the doorbell (`lib/messaging/doorbell.ts`: ids only, the content is always
 * fetched through the API) also refresh them. What a family or a tutor wrote, the age band, the subject and the tutor's name
 * live only in this in-memory cache, briefly: never in a URL (ids only), storage, the page title, a toast or a log.
 */
export const tik = {
  all: ["messaging", "tutor"] as const,
  capabilities: ["messaging", "tutor", "capabilities"] as const,
  inboxAll: ["messaging", "tutor", "inbox"] as const,
  inbox: (role: string) => ["messaging", "tutor", "inbox", role] as const,
  inquiry: (id: string) => ["messaging", "tutor", "inquiry", id] as const,
  messages: (id: string) => ["messaging", "tutor", "messages", id] as const,
  blocks: ["messaging", "tutor", "blocks"] as const,
  terms: ["tutors", "terms"] as const,
};

/** A conversation is dropped from memory shortly after it is left. */
export const INQUIRY_GC_MS = 60_000;
/** The messages of a conversation are gone from memory as soon as it is left. */
export const MESSAGES_GC_MS = 0;
/** What the capabilities and the family notice answer changes rarely. */
export const CAPABILITIES_STALE_MS = 5 * 60_000;
