import "server-only";
import { headers } from "next/headers";
import { getLocale } from "next-intl/server";
import { createApiClient } from "@school/api-client";
import { forwardedIdentityHeaders, forwardingConfig } from "./client-ip";
import { getApiOrigin } from "./env";
import { getAccessToken } from "./session";

/**
 * Typed API client for Server Components, Server Actions and Route Handlers.
 * Talks to the API directly (no BFF hop) with the session's bearer token.
 *
 * `locale` is the Accept-Language sent upstream. In Server Components omit it
 * (next-intl resolves it); Server Actions and Route Handlers can't read root
 * params, so they pass it explicitly.
 */
export async function createServerApi(locale?: string) {
  const resolved = locale ?? (await getLocale());
  return createApiClient({
    baseUrl: getApiOrigin(),
    getAccessToken,
    getLocale: () => resolved,
    // The real client address of the browser (when the deployment is set up for it), so the API's limits count the browser.
    getHeaders: async () => {
      const config = forwardingConfig();
      return config ? forwardedIdentityHeaders(await headers(), config) : {};
    },
  });
}
