import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';
import { authApi } from '@/lib/http';

import type { IssuedTokens } from './refresh';

export interface OtpChallenge {
  codeLength: number;
  /** Seconds the code stays valid. */
  expiresIn: number;
}

/**
 * Asks the backend to send a sign-in code. The answer is the same whether or not an account exists. `country` is the
 * one the number was entered in (D42); absent means the platform default on the API side.
 */
export function requestOtp(phone: string, country?: string): Promise<OtpChallenge> {
  return request(async () => {
    const accepted = unwrap(
      await authApi.POST('/api/v1/auth/otp/request', { body: { phone, ...(country ? { country } : {}) } }),
    );
    return { codeLength: accepted.codeLength, expiresIn: accepted.expiresIn };
  });
}

/** Exchanges the code for a token pair (400 `auth.invalid_code`, 429 `auth.rate_limited`). */
export function verifyOtp(phone: string, code: string): Promise<IssuedTokens> {
  return request(async () => unwrap(await authApi.POST('/api/v1/auth/otp/verify', { body: { phone, code } })));
}

/** Exchanges a class QR token or text code for a token pair (400 `auth.invalid_code`, 429 `auth.rate_limited`). */
export function signInWithLoginCode(code: string): Promise<IssuedTokens> {
  return request(async () => unwrap(await authApi.POST('/api/v1/auth/login-code', { body: { code } })));
}

/**
 * Signs in with an e-mail address, phone number or username and a password. Every refusal (unknown account, wrong password,
 * locked account, a school that does not allow passwords) is the same 400 `auth.invalid_credentials`; 429 carries `Retry-After`.
 * `country` reads a phone number typed without its country code (D42).
 */
export function signInWithPassword(identifier: string, password: string, country?: string): Promise<IssuedTokens> {
  return request(async () =>
    unwrap(
      await authApi.POST('/api/v1/auth/password', {
        body: { identifier: identifier.trim(), password, ...(country ? { country } : {}) },
      }),
    ),
  );
}

/**
 * Sets a first password (no current one) or changes it. The API signs out the person's other sessions and keeps this one.
 * Not idempotent by key: a repeat after a lost answer fails with `password.current_invalid` and the person types it again.
 */
export function changeMyPassword(newPassword: string, currentPassword?: string): Promise<void> {
  return request(async () => {
    const { error, response } = await api.PUT('/api/v1/me/password', {
      body: { newPassword, ...(currentPassword !== undefined ? { currentPassword } : {}) },
    });
    if (error !== undefined || !response.ok) unwrap({ error, response });
  });
}

/** The signed-in user's profile and grants. Goes through the authenticated client. */
export function loadMe() {
  return request(async () => unwrap(await api.GET('/api/v1/me')));
}

/** Revokes this device's session on the server. Best effort: callers ignore failures. */
export async function logout(refreshToken: string): Promise<void> {
  try {
    await authApi.POST('/api/v1/auth/logout', { body: { refreshToken } });
  } catch {
    // Offline or timed out: the local sign-out has already happened.
  }
}
