import type { FeedCapabilities } from './types';

export type ClassComposeKind = 'post' | 'contribution';

/** What the "+" of a class feed can start, from the API's capabilities only; empty means no button. */
export function classComposeKinds(can: Pick<FeedCapabilities, 'canPost' | 'canContribute'> | undefined): ClassComposeKind[] {
  return [...(can?.canPost ? (['post'] as const) : []), ...(can?.canContribute ? (['contribution'] as const) : [])];
}
