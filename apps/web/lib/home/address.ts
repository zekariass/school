/**
 * The address on demand (M48w). The home address is the most sensitive field of the marketplace: it is read only when the person
 * presses "Show the address", the answer is `no-store` and audited by the API, and it is held in **one component's state** for
 * a short while. It is never a query (`useQuery` would keep it in the cache and refetch it), never in a mutation that is kept
 * (`gcTime` 0 and the mutation is reset at once), and never in an address bar, storage, the document title, a toast or a log.
 * This file holds the pure parts: the options of the one-shot read, and for how long an address stays on the screen.
 */
import type { HomeAddress } from "./types";

/** An address stays on the screen for two minutes at most, then the button is offered again (the API counts every read). */
export const ADDRESS_SHOWN_MS = 2 * 60_000;

/**
 * The options of the mutation that reads an address. `gcTime: 0` removes the mutation from the cache as soon as nothing
 * observes it; the component copies the answer into its own state and resets the mutation, so the cache never holds it.
 */
export function addressReadOptions(read: () => Promise<HomeAddress>) {
  return { gcTime: 0, retry: false, mutationFn: read } as const;
}

/**
 * How long to show an address that is readable until `readableUntil` at `now`: the usual two minutes, or less when the
 * window closes sooner; 0 when it has closed already.
 */
export function shownForMs(readableUntil: string | undefined, now: number): number {
  const end = readableUntil ? Date.parse(readableUntil) : Number.NaN;
  if (Number.isNaN(end)) return ADDRESS_SHOWN_MS;
  return Math.max(0, Math.min(ADDRESS_SHOWN_MS, end - now));
}

/** What the screen holds while an address is shown, and nothing else of it. */
export interface ShownAddress {
  address: string;
  /** The requesting adult's given name: the API sends it to the tutor only, and only here. */
  requesterName: string | undefined;
  readableUntil: string | undefined;
}

export function toShown(answer: HomeAddress): ShownAddress | null {
  return answer.address ? { address: answer.address, requesterName: answer.requesterName || undefined, readableUntil: answer.readableUntil } : null;
}
