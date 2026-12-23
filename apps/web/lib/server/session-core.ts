/**
 * Session primitives shared by `proxy.ts`, Route Handlers and Server Components:
 * cookie names and options, JWT expiry reading and the refresh decision.
 *
 * Deliberately free of `server-only` and `next/headers` so that the proxy (which
 * runs in its own bundle) and unit tests can import it. Nothing here verifies
 * signatures: the access token's `exp` is only used to decide whether to refresh;
 * the API is the authority on whether a token is valid.
 */

/**
 * Session cookies are `__Host-` cookies when they are `Secure` (production): the browser then accepts them only with
 * `Secure`, `Path=/` and no `Domain`, so neither a sibling subdomain nor a plain-http response can set or shadow them.
 * `next dev` over http cannot set `Secure` cookies on every browser, so development keeps the bare names.
 */
export function sessionCookieNames(secure: boolean): { access: string; refresh: string } {
  const prefix = secure ? "__Host-" : "";
  return { access: `${prefix}sch_at`, refresh: `${prefix}sch_rt` };
}

export function isSecureEnvironment(): boolean {
  return process.env.NODE_ENV === "production";
}

const NAMES = sessionCookieNames(isSecureEnvironment());
export const ACCESS_TOKEN_COOKIE = NAMES.access;
export const REFRESH_TOKEN_COOKIE = NAMES.refresh;

/** Refresh when the access token has this many seconds (or fewer) left. */
export const REFRESH_SKEW_SECONDS = 60;

export interface SessionTokens {
  accessToken: string;
  /** Seconds. */
  accessTokenMaxAge: number;
  refreshToken: string;
  /** Seconds. */
  refreshTokenMaxAge: number;
}

export interface SessionCookieOptions {
  httpOnly: true;
  secure: boolean;
  sameSite: "lax";
  path: "/";
  maxAge: number;
}

/**
 * httpOnly (no JavaScript access), `Secure` in production (with the `__Host-` names), `SameSite=Lax`,
 * site-wide and without `Domain`. `maxAge` is in seconds and is clamped to at least 1 so a bad
 * response from the API can never produce a session cookie.
 */
export function buildSessionCookieOptions(maxAgeSeconds: number, secure: boolean): SessionCookieOptions {
  return {
    httpOnly: true,
    secure,
    sameSite: "lax",
    path: "/",
    maxAge: Math.max(1, Math.floor(maxAgeSeconds)),
  };
}

/**
 * Options that expire a session cookie. A `__Host-` cookie is only replaced (and so only deleted) by a `Set-Cookie` with the
 * same `Secure` and `Path=/`, so never delete one by name alone.
 */
export function buildExpiredSessionCookieOptions(secure: boolean): Omit<SessionCookieOptions, "maxAge"> & { maxAge: 0 } {
  return { ...buildSessionCookieOptions(1, secure), maxAge: 0 };
}

/**
 * U-51 cookies, named like the session cookies: the pending second-factor challenge (`sch_mfa`, httpOnly, minutes; the token is the
 * credential of the second sign-in step and never reaches JavaScript) and this browser's device id (`sch_dev`, httpOnly, 400 days;
 * a random value the API stores only as a hash, so it can tell the owner about a sign-in on a new device: no fingerprint).
 */
export function secondFactorCookieNames(secure: boolean): { challenge: string; device: string } {
  const prefix = secure ? "__Host-" : "";
  return { challenge: `${prefix}sch_mfa`, device: `${prefix}sch_dev` };
}

const SECOND_FACTOR_NAMES = secondFactorCookieNames(isSecureEnvironment());
export const CHALLENGE_COOKIE = SECOND_FACTOR_NAMES.challenge;
export const DEVICE_COOKIE = SECOND_FACTOR_NAMES.device;

/** The longest a browser keeps a cookie (400 days). */
export const DEVICE_COOKIE_MAX_AGE = 400 * 24 * 3600;

/** The API's header for the device id (identity `SignInDevices.HEADER`). */
export const DEVICE_HEADER = "x-school-device";

const DEVICE_ID = /^[A-Za-z0-9_-]{22,64}$/;

/** True for a device id this server made (base64url, 22 to 64 characters); anything else is replaced. */
export function isDeviceId(value: string | null | undefined): value is string {
  return typeof value === "string" && DEVICE_ID.test(value);
}

/** A new device id: 128 random bits, base64url. */
export function newDeviceId(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export interface SecondFactorChallenge {
  token: string;
  /** Seconds. */
  expiresIn: number;
}

/** The API's 202 answer to a first factor of an account with a second factor (`SecondFactorChallengeResponse`), or null. */
export function challengeFromResponse(body: unknown): SecondFactorChallenge | null {
  if (typeof body !== "object" || body === null) return null;
  const { challengeToken, expiresIn } = body as Record<string, unknown>;
  if (typeof challengeToken !== "string" || !/^[A-Za-z0-9_-]{20,64}$/.test(challengeToken)) return null;
  if (typeof expiresIn !== "number" || !Number.isFinite(expiresIn) || expiresIn <= 0) return null;
  return { token: challengeToken, expiresIn: Math.min(expiresIn, 900) };
}

/** Maps the API's token response onto cookie lifetimes. */
export function tokensFromResponse(body: unknown): SessionTokens | null {
  if (typeof body !== "object" || body === null) return null;
  const b = body as Record<string, unknown>;
  const { accessToken, refreshToken, accessTokenExpiresIn, refreshTokenExpiresIn } = b;
  if (
    typeof accessToken !== "string" ||
    typeof refreshToken !== "string" ||
    typeof accessTokenExpiresIn !== "number" ||
    typeof refreshTokenExpiresIn !== "number" ||
    !accessToken ||
    !refreshToken
  ) {
    return null;
  }
  return {
    accessToken,
    refreshToken,
    accessTokenMaxAge: accessTokenExpiresIn,
    refreshTokenMaxAge: refreshTokenExpiresIn,
  };
}

/**
 * The `exp` claim (seconds since the epoch) of a JWT, read WITHOUT verifying the
 * signature, or null when the token is malformed. Never trust the result for
 * anything but scheduling a refresh.
 */
export function readJwtExpiry(token: string | null | undefined): number | null {
  if (!token) return null;
  const parts = token.split(".");
  if (parts.length !== 3 || !parts[1]) return null;
  try {
    const base64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
    const json = new TextDecoder().decode(Uint8Array.from(atob(padded), (c) => c.charCodeAt(0)));
    const payload: unknown = JSON.parse(json);
    if (typeof payload !== "object" || payload === null) return null;
    const exp = (payload as { exp?: unknown }).exp;
    return typeof exp === "number" && Number.isFinite(exp) ? exp : null;
  } catch {
    return null;
  }
}

export type RefreshDecision = "none" | "refresh";

/**
 * Refresh when a refresh token exists and the access token is missing, unreadable
 * or about to expire. Without a refresh token there is nothing to do (the
 * request proceeds and the API answers 401 if the access token is bad).
 */
export function decideRefresh(input: {
  accessToken: string | null | undefined;
  refreshToken: string | null | undefined;
  /** Epoch milliseconds. */
  now: number;
  skewSeconds?: number;
}): RefreshDecision {
  if (!input.refreshToken) return "none";
  const exp = readJwtExpiry(input.accessToken);
  if (exp === null) return "refresh";
  const skew = input.skewSeconds ?? REFRESH_SKEW_SECONDS;
  return exp * 1000 - input.now <= skew * 1000 ? "refresh" : "none";
}
