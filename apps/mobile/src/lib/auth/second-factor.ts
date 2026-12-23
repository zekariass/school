import type { IssuedTokens } from './refresh';

/**
 * The second factor at sign-in (U-51), pure so vitest can test it. A first factor (a code or a password) of an account with a second
 * factor answers 202 with a challenge instead of tokens; the challenge is the credential of the second step, so it lives in memory
 * only (never in a route param, storage, the query cache or a log) and is dropped when it is used, expires or the person goes back.
 */
export type SignInOutcome =
  | { kind: 'signedIn'; tokens: IssuedTokens }
  | { kind: 'secondFactor'; challengeToken: string; expiresIn: number };

const CHALLENGE = /^[A-Za-z0-9_-]{20,64}$/;

/** Reads the answer of `POST /auth/otp/verify` or `/auth/password` (200 tokens, 202 challenge); null for anything else. */
export function signInOutcome(data: unknown): SignInOutcome | null {
  if (typeof data !== 'object' || data === null) return null;
  const body = data as Record<string, unknown>;
  if (typeof body.challengeToken === 'string' && CHALLENGE.test(body.challengeToken)) {
    const expiresIn = typeof body.expiresIn === 'number' && body.expiresIn > 0 ? Math.min(body.expiresIn, 900) : 300;
    return { kind: 'secondFactor', challengeToken: body.challengeToken, expiresIn };
  }
  if (typeof body.accessToken === 'string' && typeof body.refreshToken === 'string' && typeof body.accessTokenExpiresIn === 'number') {
    return {
      kind: 'signedIn',
      tokens: { accessToken: body.accessToken, refreshToken: body.refreshToken, accessTokenExpiresIn: body.accessTokenExpiresIn },
    };
  }
  return null;
}

interface PendingChallenge {
  token: string;
  /** Epoch ms. */
  expiresAt: number;
}

let pending: PendingChallenge | null = null;

/** Keeps the challenge of the sign-in in progress (memory only). */
export function holdChallenge(token: string, expiresIn: number, now: number = Date.now()): void {
  pending = { token, expiresAt: now + expiresIn * 1000 };
}

/** The live challenge, or null when there is none or it expired (an expired one is forgotten). */
export function heldChallenge(now: number = Date.now()): PendingChallenge | null {
  if (pending && pending.expiresAt <= now) pending = null;
  return pending;
}

/** Forgets the challenge (used, refused for good, or the person went back). */
export function dropChallenge(): void {
  pending = null;
}
