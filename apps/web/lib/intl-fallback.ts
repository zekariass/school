import type { IntlError } from "next-intl";
import { missingMessageText } from "@school/i18n/fallback";

/**
 * What the app does when a message is missing from every catalog, English included (a typo in a key, or a key built
 * at run time that no catalog has): a person never reads a key. Production shows nothing and development shows the key,
 * so the gap is found. A message that only a language lacks never gets here: `catalogFor` lays English under it.
 * Shared by the server config (`i18n/request.ts`) and the client provider (`components/intl-provider.tsx`).
 */
export function intlMessageFallback(
  { namespace, key }: { error: IntlError; key: string; namespace?: string },
  development = process.env.NODE_ENV !== "production",
): string {
  return missingMessageText(namespace ? `${namespace}.${key}` : key, development);
}

/** Missing messages are reported in development only (a production page must not fill the console or the logs). */
export function reportIntlError(error: IntlError, development = process.env.NODE_ENV !== "production"): void {
  if (error.code === "MISSING_MESSAGE") {
    if (development) console.warn(error.message);
    return;
  }
  console.error(error);
}
