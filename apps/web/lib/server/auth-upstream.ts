import { filterResponseHeaders } from "@/lib/bff";
import { forwardedIdentityHeaders } from "./client-ip";
import { getApiOrigin } from "./env";
import { DEVICE_HEADER } from "./session-core";

const TIMEOUT_MS = 15_000;

/**
 * POSTs JSON to a public `/api/v1/auth/*` endpoint; null when the API is unreachable. `from` is the browser's request: its real
 * client address (when the deployment is set up for it) goes to the API with the shared secret, so sign-in limits count the browser
 * and not the web server (U-40). `device` (U-51) is this browser's device id from its httpOnly cookie, so the API can tell the owner
 * about a sign-in on a new device; only the steps that finish a sign-in send it.
 */
export async function postAuth(
  path: "otp/request" | "otp/verify" | "password" | "login-code" | "logout" | "mfa/verify",
  body: unknown,
  locale: string,
  from: Request,
  device?: string,
): Promise<Response | null> {
  try {
    return await fetch(`${getApiOrigin()}/api/v1/auth/${path}`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        accept: "application/json, application/problem+json",
        "accept-language": locale,
        ...forwardedIdentityHeaders(from.headers),
        ...(device ? { [DEVICE_HEADER]: device } : {}),
      },
      body: JSON.stringify(body),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
  } catch {
    return null;
  }
}

/**
 * POSTs JSON to a public `/api/v1/invitations/*` endpoint WITHOUT any session token (a signed-in
 * visitor of an invitation link is treated like anyone else); null when the API is unreachable.
 * `from` is the browser's request (see `postAuth`).
 */
export async function postInvitation(
  path: "preview" | "otp" | "accept",
  body: unknown,
  locale: string,
  from: Request,
): Promise<Response | null> {
  try {
    return await fetch(`${getApiOrigin()}/api/v1/invitations/${path}`, {
      method: "POST",
      headers: {
        "content-type": "application/json",
        accept: "application/json, application/problem+json",
        "accept-language": locale,
        ...forwardedIdentityHeaders(from.headers),
      },
      body: JSON.stringify(body),
      cache: "no-store",
      redirect: "error",
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
  } catch {
    return null;
  }
}

/** The API's answer, unchanged apart from a header allowlist (status, problem body, Retry-After). */
export function relay(upstream: Response): Response {
  return new Response(upstream.body, {
    status: upstream.status,
    headers: filterResponseHeaders(upstream.headers),
  });
}

export { parseDestination, type Destination } from "./destination-input";
