import { createApiClient, type ApiClient } from "@school/api-client";
import { stepUpFetch } from "@/lib/step-up";

let client: ApiClient | undefined;

/**
 * Browser API client. It talks to our own origin's BFF (/api/bff/…), which
 * attaches the session token server-side, so no token is ever readable here.
 * A refusal that asks for the second factor (U-51) opens the step-up dialog and
 * the call is repeated once (`stepUpFetch`).
 */
export function getBrowserApi(): ApiClient {
  client ??= createApiClient({
    baseUrl: `${window.location.origin}/api/bff`,
    getLocale: () => document.documentElement.lang || undefined,
    fetch: stepUpFetch,
  });
  return client;
}
