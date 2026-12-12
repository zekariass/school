/**
 * The venue on demand (M47d). Where a HOME group class is held is the most sensitive field of these screens (children are taught there):
 * it is read only when the person presses "Show the place", the answer is `no-store` and audited by the API, and it is held in **one
 * component's state** for a short while. It is never a query (`useQuery` would keep it in the cache and refetch it), never in a mutation
 * that is kept (`gcTime` 0 and the mutation is reset at once), and never in an address bar, storage, the document title, a toast or a log.
 * Same rules as the home address (`lib/home/address.ts`, M48w); this file holds the pure parts.
 */
import { shownForMs } from "@/lib/home/address";
import type { GroupVenue } from "./types";

export { shownForMs };

/** The options of the mutation that reads a venue: `gcTime: 0`, no retry; the component copies the answer and resets the mutation. */
export function venueReadOptions(read: () => Promise<GroupVenue>) {
  return { gcTime: 0, retry: false, mutationFn: read } as const;
}

/** The options of the mutation that gives a venue: the typed words are the mutation's variable, so it must not outlive the call. */
export function venueSaveOptions(put: (venue: string) => Promise<unknown>) {
  return { gcTime: 0, retry: false, mutationFn: put } as const;
}

/** What the screen holds while a venue is shown, and nothing else of it. */
export interface ShownVenue {
  venue: string;
  readableUntil: string | undefined;
}

export function toShownVenue(answer: GroupVenue): ShownVenue | null {
  return answer.venue ? { venue: answer.venue, readableUntil: answer.readableUntil } : null;
}
