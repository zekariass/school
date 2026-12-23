import "server-only";
import { cookies } from "next/headers";
import {
  ACCESS_TOKEN_COOKIE,
  CHALLENGE_COOKIE,
  DEVICE_COOKIE,
  DEVICE_COOKIE_MAX_AGE,
  REFRESH_TOKEN_COOKIE,
  buildExpiredSessionCookieOptions,
  buildSessionCookieOptions,
  isDeviceId,
  isSecureEnvironment,
  newDeviceId,
  type SecondFactorChallenge,
  type SessionTokens,
} from "./session-core";

export { ACCESS_TOKEN_COOKIE, REFRESH_TOKEN_COOKIE, type SessionTokens } from "./session-core";

export async function getAccessToken(): Promise<string | null> {
  const store = await cookies();
  return store.get(ACCESS_TOKEN_COOKIE)?.value ?? null;
}

export async function getRefreshToken(): Promise<string | null> {
  const store = await cookies();
  return store.get(REFRESH_TOKEN_COOKIE)?.value ?? null;
}

/** Server Actions and Route Handlers only: cookies can't be set while rendering. */
export async function setSessionCookies(tokens: SessionTokens): Promise<void> {
  const store = await cookies();
  const secure = isSecureEnvironment();
  store.set(
    ACCESS_TOKEN_COOKIE,
    tokens.accessToken,
    buildSessionCookieOptions(tokens.accessTokenMaxAge, secure),
  );
  store.set(
    REFRESH_TOKEN_COOKIE,
    tokens.refreshToken,
    buildSessionCookieOptions(tokens.refreshTokenMaxAge, secure),
  );
}

/**
 * U-51: keeps the challenge of a sign-in's second step in an httpOnly cookie for as long as the API keeps it (Route Handlers only).
 * The token never reaches the browser's JavaScript.
 */
export async function setChallengeCookie(challenge: SecondFactorChallenge): Promise<void> {
  const store = await cookies();
  store.set(CHALLENGE_COOKIE, challenge.token, buildSessionCookieOptions(challenge.expiresIn, isSecureEnvironment()));
}

export async function getChallengeCookie(): Promise<string | null> {
  const store = await cookies();
  return store.get(CHALLENGE_COOKIE)?.value ?? null;
}

export async function clearChallengeCookie(): Promise<void> {
  const store = await cookies();
  store.set(CHALLENGE_COOKIE, "", buildExpiredSessionCookieOptions(isSecureEnvironment()));
}

/**
 * U-51: this browser's device id for the API's "sign-in on a new device" notice: the httpOnly cookie, created (random) when it is
 * missing or malformed. Route Handlers only (they may set cookies).
 */
export async function deviceIdForSignIn(): Promise<string> {
  const store = await cookies();
  const current = store.get(DEVICE_COOKIE)?.value;
  if (isDeviceId(current)) return current;
  const created = newDeviceId();
  store.set(DEVICE_COOKIE, created, buildSessionCookieOptions(DEVICE_COOKIE_MAX_AGE, isSecureEnvironment()));
  return created;
}

/** Server Actions and Route Handlers only. */
export async function clearSessionCookies(): Promise<void> {
  const store = await cookies();
  const expired = buildExpiredSessionCookieOptions(isSecureEnvironment());
  store.set(ACCESS_TOKEN_COOKIE, "", expired);
  store.set(REFRESH_TOKEN_COOKIE, "", expired);
}
