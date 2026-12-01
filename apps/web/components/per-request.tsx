import { connection } from "next/server";
import type { ReactNode } from "react";

/**
 * Renders its children for each request instead of at build time. Always inside `<Suspense>`.
 *
 * Scripts that Next.js and React write while answering a request carry the request's CSP nonce (lib/server/csp.ts); the
 * shells prerendered at build time cannot. Two uses:
 * - once, empty, in the root layout: no page is then served entirely from its prerender, so its data scripts are
 *   written per request (with the nonce);
 * - around the content of a `<Suspense>` that would otherwise finish at build time and be streamed in by an inline
 *   script without a nonce (React does that for large or image-bearing boundaries). `scripts/check-csp-shells.mjs`
 *   (run by `npm run build`) names such a page.
 */
export async function PerRequest({ children }: { children?: ReactNode }) {
  await connection();
  return children ?? null;
}
