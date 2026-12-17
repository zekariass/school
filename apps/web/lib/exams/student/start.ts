import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

import { isSignedOut } from "./errors";

/** Whoever the browser is signed in as at this moment (asked afresh, never from a cache). */
export const fetchSignedInUserId = async (): Promise<string> =>
  unwrap(await getBrowserApi().GET("/api/v1/me", { cache: "no-store", signal: AbortSignal.timeout(20_000) })).id;

export type StartForPage<T> =
  | { kind: "started"; value: T }
  /** Somebody else, or nobody, is signed in: the page must be loaded again for them. Nothing was started. */
  | { kind: "otherUser" }
  /** Who is signed in could not be asked. Nothing was started. */
  | { kind: "unchecked"; error: unknown };

/**
 * Starts (or continues) an exam from a page only while the browser is still signed in as the user that page was built for: a
 * tab left open through another sign-in starts nothing.
 */
export async function startForPageUser<T>(pageUserId: string, signedInUserId: () => Promise<string>, start: () => Promise<T>): Promise<StartForPage<T>> {
  let current: string;
  try {
    current = await signedInUserId();
  } catch (error) {
    return isSignedOut(error) ? { kind: "otherUser" } : { kind: "unchecked", error };
  }
  if (current !== pageUserId) return { kind: "otherUser" };
  return { kind: "started", value: await start() };
}
