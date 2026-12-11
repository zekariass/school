/**
 * The address on demand (M48p). The home address is the most sensitive field of the marketplace: it is read only when the person
 * presses "Show the address", the answer is `no-store` and audited by the API, and it is held in **one component's state** for
 * a short while. It is never a query (`useQuery` would keep it in the cache and refetch it), never in a mutation that is kept
 * (`gcTime` 0 and the mutation is reset at once), and never in a route, storage, a notification, a log or a screenshot-able
 * resting state (it is dropped when the app leaves the foreground). This file holds the pure parts: the options of the one-shot
 * read and of the one-shot save (both `networkMode: 'always'`: offline they fail at once and the error is shown, instead of the call being
 * **paused with its variables** until the network returns, which is how an address could reach a persisted cache; the persisted
 * cache also drops every mutation, `shouldDehydrateMutation`), and for how long an address stays on the screen.
 */
import type { HomeAddress } from './types';

/** An address stays on the screen for two minutes at most, then the button is offered again (the API counts every read). */
export const ADDRESS_SHOWN_MS = 2 * 60_000;

/**
 * The options of the mutation that reads an address. `gcTime: 0` removes the mutation from the cache as soon as nothing
 * observes it; the component copies the answer into its own state and resets the mutation, so the cache never holds it.
 */
export function addressReadOptions(read: () => Promise<HomeAddress>) {
  return { gcTime: 0, retry: false, networkMode: 'always', mutationFn: read } as const;
}

/**
 * The options of the mutation that gives an address (`PUT .../address`). `gcTime: 0` and no retry, like the read: the typed address
 * is the mutation's **variable**, so it must not outlive the call (see `saveAddressThrough`).
 */
export function addressSaveOptions(put: (address: string) => Promise<unknown>) {
  return { gcTime: 0, retry: false, networkMode: 'always', mutationFn: put } as const;
}

export type SaveResult = { ok: true } | { ok: false; error: unknown };

/**
 * Sends the typed address through a mutation and **resets the mutation whatever happened**, so neither its variables (the address)
 * nor its error stay in the mutation cache while the form stays on the screen. The caller keeps only the outcome (and, after a
 * failure, the error to show) in its own state.
 */
export async function saveAddressThrough(save: { run: (address: string) => Promise<unknown>; reset: () => void }, address: string): Promise<SaveResult> {
  try {
    await save.run(address);
    return { ok: true };
  } catch (error) {
    return { ok: false, error };
  } finally {
    save.reset();
  }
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

/** The app states in which a shown address is dropped: anything but the foreground (the task switcher takes a picture of the screen). */
export const dropsAddressIn = (appState: string): boolean => appState !== 'active';
