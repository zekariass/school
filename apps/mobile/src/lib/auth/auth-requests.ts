import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';
import { authApi } from '@/lib/http';

import type { IssuedTokens } from './refresh';
import { signInOutcome, type SignInOutcome } from './second-factor';

/**
 * U-51: the phone's device id goes with the steps that finish a sign-in, so the API can tell the owner about a sign-in on a new
 * device (it stores only a hash; no fingerprint). The id is the install's own random one (`lib/db/device-id.ts`), loaded lazily; when
 * it cannot be read the sign-in goes on without it.
 */
async function deviceHeaders(): Promise<Record<string, string>> {
  try {
    const { getDeviceId } = await import('@/lib/db/device-id');
    return { 'X-School-Device': await getDeviceId() };
  } catch {
    return {};
  }
}

/** The 200 (tokens) or 202 (second factor) of a first factor; anything else is the API's problem. */
function outcomeOf(result: { data?: unknown; error?: unknown; response: Response }): SignInOutcome {
  const outcome = result.error === undefined ? signInOutcome(result.data) : null;
  if (!outcome) unwrap({ ...result, data: undefined });
  return outcome as SignInOutcome;
}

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

/**
 * Exchanges the code for a token pair, or (U-51) a second-factor challenge for an account that has one (400 `auth.invalid_code`,
 * 429 `auth.rate_limited`).
 */
export function verifyOtp(phone: string, code: string): Promise<SignInOutcome> {
  return request(async () =>
    outcomeOf(await authApi.POST('/api/v1/auth/otp/verify', { body: { phone, code }, headers: await deviceHeaders() })),
  );
}

/** The same request by e-mail: a code reaches only an account whose address is verified, and the answer never says which. */
export function requestEmailOtp(email: string): Promise<OtpChallenge> {
  return request(async () => {
    const accepted = unwrap(await authApi.POST('/api/v1/auth/otp/request', { body: { email } }));
    return { codeLength: accepted.codeLength, expiresIn: accepted.expiresIn };
  });
}

/** `verifyOtp` for a code sent by e-mail. */
export function verifyEmailOtp(email: string, code: string): Promise<SignInOutcome> {
  return request(async () =>
    outcomeOf(await authApi.POST('/api/v1/auth/otp/verify', { body: { email, code }, headers: await deviceHeaders() })),
  );
}

/**
 * The second step of a sign-in (U-51): the challenge of the first step and a code of the authenticator app or a recovery code.
 * 400 `mfa.invalid_code` while attempts are left, 400 `mfa.challenge_invalid` when the sign-in must start again, 429 with
 * `Retry-After`.
 */
export function verifySecondFactor(challengeToken: string, code: string): Promise<IssuedTokens> {
  return request(async () =>
    unwrap(await authApi.POST('/api/v1/auth/mfa/verify', { body: { challengeToken, code }, headers: await deviceHeaders() })),
  );
}

/** Proves the second factor for the signed-in session (the step-up prompt); 204 on success. */
export function verifySecondFactorForSession(code: string): Promise<void> {
  return request(async () => {
    const { error, response } = await api.POST('/api/v1/me/mfa/verify', { body: { code } });
    if (error !== undefined || !response.ok) unwrap({ error, response });
  });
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
export function signInWithPassword(identifier: string, password: string, country?: string): Promise<SignInOutcome> {
  return request(async () =>
    outcomeOf(
      await authApi.POST('/api/v1/auth/password', {
        body: { identifier: identifier.trim(), password, ...(country ? { country } : {}) },
        headers: await deviceHeaders(),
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
