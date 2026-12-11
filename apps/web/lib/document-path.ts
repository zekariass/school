/**
 * The address of a page of the app for a link that must be a whole document load (a plain anchor, `window.location.assign`):
 * the language in front (this app's routing always prefixes it, `i18n/routing.ts`), the path, and a query of plain strings.
 * Pure, so it is tested without the router.
 */
import { routing } from "@/i18n/routing";

/** A path of the app (without its language) and, when it needs one, a query of plain strings. */
export type DocumentHref = string | { pathname: string; query?: Record<string, string> };

export function documentPath(href: DocumentHref, locale: string): string {
  // `localePrefix: "always"` is what makes the prefix unconditional; a change of the routing must change this on purpose.
  if (routing.localePrefix !== "always") throw new Error("documentPath assumes localePrefix: always");
  const { pathname, query } = typeof href === "string" ? { pathname: href, query: undefined } : href;
  const search = query && Object.keys(query).length > 0 ? `?${new URLSearchParams(query).toString()}` : "";
  return `/${locale}${pathname === "/" ? "" : pathname}${search}`;
}
