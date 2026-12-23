/**
 * Pure helpers for the BFF route handler (app/api/bff/[...path]/route.ts):
 * the browser talks to /api/bff/api/v1/… and the handler forwards to the API.
 * Everything here is allowlist-based so the BFF can't become an open proxy.
 */

const SEGMENT = /^[A-Za-z0-9._~-]+$/;

const REQUEST_HEADER_ALLOWLIST = [
  "accept",
  "accept-language",
  "content-type",
  "idempotency-key",
  "x-request-id",
] as const;

/** Headers only the web server may send to the API (the shared secret and the client address it vouches for). */
const IDENTITY_HEADERS = ["x-school-web-secret", "x-school-client-ip"] as const;

const RESPONSE_HEADER_ALLOWLIST = [
  "content-type",
  "x-request-id",
  "cache-control",
  "retry-after",
  "vary",
  "idempotent-replayed",
] as const;

/** Only the versioned public API is reachable (never actuator, docs, etc.). */
export function isAllowedUpstreamPath(segments: readonly string[]): boolean {
  if (segments.length < 3) return false;
  if (segments[0] !== "api" || segments[1] !== "v1") return false;
  return segments.every((s) => s !== "." && s !== ".." && SEGMENT.test(s));
}

/**
 * Endpoints that answer with a token pair. Only dedicated Route Handlers call them, because they
 * put the tokens in httpOnly cookies: the BFF would hand the tokens to the browser's JavaScript.
 */
const TOKEN_ISSUING = [
  ["auth", "otp", "verify"],
  ["auth", "password"],
  ["auth", "login-code"],
  // U-51: the second step of a sign-in (its own Route Handler, /api/auth/mfa/verify)
  ["auth", "mfa", "verify"],
  ["auth", "refresh"],
  ["invitations", "accept"],
] as const;

export function isTokenIssuingPath(segments: readonly string[]): boolean {
  const rest = segments.slice(2).map((s) => s.toLowerCase());
  return TOKEN_ISSUING.some((path) => path.length === rest.length && path.every((p, i) => p === rest[i]));
}

/** Upstream URL for a request, or null when the path isn't allowed. */
export function buildUpstreamUrl(
  origin: string,
  segments: readonly string[],
  search: string,
): URL | null {
  if (!isAllowedUpstreamPath(segments) || isTokenIssuingPath(segments)) return null;
  const base = origin.replace(/\/+$/, "");
  return new URL(`${base}/${segments.join("/")}${search}`);
}

/**
 * Headers forwarded upstream: an allowlist, so the browser's Cookie and
 * Authorization never reach the API. The BFF attaches its own bearer token.
 */
export function buildUpstreamHeaders(
  incoming: Headers,
  accessToken?: string | null,
  forwarded: Readonly<Record<string, string>> = {},
): Headers {
  const out = new Headers();
  for (const name of REQUEST_HEADER_ALLOWLIST) {
    const value = incoming.get(name);
    if (value) out.set(name, value);
  }
  // Whatever a browser sent as the web server's identity or "client address" is discarded, even if the allowlist ever grows:
  // only the web server itself (`forwarded`, from lib/server/client-ip.ts) may name the client to the API.
  for (const name of IDENTITY_HEADERS) out.delete(name);
  for (const [name, value] of Object.entries(forwarded)) out.set(name, value);
  if (accessToken) out.set("authorization", `Bearer ${accessToken}`);
  return out;
}

export function filterResponseHeaders(upstream: Headers): Headers {
  const out = new Headers();
  for (const name of RESPONSE_HEADER_ALLOWLIST) {
    const value = upstream.get(name);
    if (value) out.set(name, value);
  }
  return out;
}

export interface BffProblem {
  type: string;
  title: string;
  status: number;
  code: string;
}

export function bffProblem(code: string, status: number, title: string): BffProblem {
  return { type: `urn:school:problem:${code}`, title, status, code };
}
