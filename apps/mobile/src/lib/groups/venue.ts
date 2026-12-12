/**
 * The venue on demand (M47d). Where a HOME group class is held is the most sensitive field of these screens (children are taught
 * there): it is read only when the person presses "Show the place", the answer is `no-store` and audited by the API, and it is held in
 * **one component's state** for a short while. It is never a query (`useQuery` would keep it in the cache and refetch it), never in a
 * mutation that is kept (`gcTime` 0, `networkMode: 'always'`, and the mutation is reset at once), and never in a route, storage, a
 * notification, a log or a screenshot (protection is turned on **before** the read is asked for, so before anything is on the screen
 * and before any sheet or modal can be mounted over it; if it cannot be turned on, nothing is read). Same rules as the home address
 * (`lib/home/address.ts`, M48p, with its review fixes) and the payout number (`lib/payouts/capture.ts`, M49p); this file holds the
 * pure parts, which the component only wires.
 */
import { ADDRESS_SHOWN_MS, dropsAddressIn, saveAddressThrough, shownForMs } from '@/lib/home/address';

import type { GroupVenue } from './types';

export { ADDRESS_SHOWN_MS as VENUE_SHOWN_MS, dropsAddressIn as dropsVenueIn, saveAddressThrough as saveVenueThrough, shownForMs };

/** The key of the screenshot protection held while a venue is on the screen. */
export const VENUE_CAPTURE_KEY = 'group-venue';

/**
 * The options of the mutation that reads a venue. `gcTime: 0` removes the mutation from the cache as soon as nothing observes it;
 * `networkMode: 'always'` makes an offline read fail at once instead of being **paused with its variables** (and the persisted cache
 * drops every mutation anyway, `shouldDehydrateMutation`). The component resets the mutation as soon as the answer is copied.
 */
export function venueReadOptions(read: () => Promise<GroupVenue>) {
  return { gcTime: 0, retry: false, networkMode: 'always', mutationFn: read } as const;
}

/** The options of the mutation that gives a venue: the typed words are the mutation's variable, so it must not outlive the call. */
export function venueSaveOptions(put: (venue: string) => Promise<unknown>) {
  return { gcTime: 0, retry: false, networkMode: 'always', mutationFn: put } as const;
}

/** What the screen holds while a venue is shown, and nothing else of it. */
export interface ShownVenue {
  venue: string;
  readableUntil: string | undefined;
}

export function toShownVenue(answer: GroupVenue): ShownVenue | null {
  return answer.venue ? { venue: answer.venue, readableUntil: answer.readableUntil } : null;
}

/** The part of the screenshot lock the reveal needs (`createCaptureLock` of `lib/payouts/capture.ts` fits). */
export interface CaptureLockLike {
  acquire: () => Promise<boolean>;
  release: () => Promise<void>;
  /** Whether protection is on right now (it is not once the person hid the venue or left while the read was on its way). */
  isHeld: () => boolean;
}

export type RevealResult =
  | { kind: 'shown'; shown: ShownVenue }
  /** The API answered with no venue (nothing is shown). */
  | { kind: 'empty' }
  /** Screenshot protection could not be turned on: nothing was read. */
  | { kind: 'unprotected' }
  /** The screen was left or put away, or protection was given back, while the answer was on its way: it is dropped, never shown. */
  | { kind: 'dropped' }
  | { kind: 'failed'; error: unknown };

/**
 * The one way a venue gets to the screen, in this order: (1) turn screenshot and recording protection on (fail closed: no protection,
 * no read), (2) ask the API through a one-shot mutation, (3) copy the answer into a plain value, (4) **reset the mutation whatever
 * happened**, (5) drop the answer if the screen is no longer in front or protection is no longer on. Protection is given back whenever nothing is shown. The caller
 * keeps `shown` in its own state, and gives protection back when it hides the venue or unmounts.
 */
export async function revealVenue(deps: { lock: CaptureLockLike; run: () => Promise<GroupVenue>; reset: () => void; isCurrent: () => boolean }): Promise<RevealResult> {
  if (!(await deps.lock.acquire())) return { kind: 'unprotected' };
  let result: RevealResult;
  try {
    const shown = toShownVenue(await deps.run());
    result = shown ? { kind: 'shown', shown } : { kind: 'empty' };
  } catch (error) {
    result = { kind: 'failed', error };
  } finally {
    deps.reset();
  }
  // Shown only with the screen in front AND protection still on: a hide, a blur or a background during the read gave it back.
  if (result.kind === 'shown' && !(deps.isCurrent() && deps.lock.isHeld())) result = { kind: 'dropped' };
  if (result.kind !== 'shown') await deps.lock.release();
  return result;
}
