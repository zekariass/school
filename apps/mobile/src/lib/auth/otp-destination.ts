import { requestEmailOtp, requestOtp, verifyEmailOtp, verifyOtp, type OtpChallenge } from './auth-requests';
import type { SignInOutcome } from './second-factor';

/** Where a sign-in code went. It is held in the screen's in-app route params only, never stored or logged. */
export type OtpDestination = { phone: string; email?: undefined } | { email: string; phone?: undefined };

const text = (value: unknown) => (typeof value === 'string' ? value : '');

/** The destination the verify screen was opened with. */
export function destinationFromParams(params: { phone?: unknown; email?: unknown }): OtpDestination {
  const email = text(params.email);
  return email ? { email } : { phone: text(params.phone) };
}

/** Sends a code to the same place again. */
export function resendCode(destination: OtpDestination): Promise<OtpChallenge> {
  return destination.email !== undefined ? requestEmailOtp(destination.email) : requestOtp(destination.phone);
}

export function verifyCode(destination: OtpDestination, code: string): Promise<SignInOutcome> {
  return destination.email !== undefined ? verifyEmailOtp(destination.email, code) : verifyOtp(destination.phone, code);
}
