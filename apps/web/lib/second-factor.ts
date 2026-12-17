/**
 * The signed-in person's own second factor (U-51), through the BFF. Secrets, recovery codes and typed codes are returned to the
 * caller's component state and nowhere else: these calls run in mutations with `gcTime: 0`, never in a query key, storage, a URL or
 * a log. Only the state (`GET /me/mfa`: on or off, required, verified) is a query.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, ensureOk, unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type SecondFactorState = S["SecondFactorState"];
export type SecondFactorEnrolment = S["SecondFactorEnrolment"];
export type SecondFactorResetReason = S["SecondFactorResetRequest"]["reasonCode"];

export const SECOND_FACTOR_RESET_REASONS: readonly SecondFactorResetReason[] = ["LOST_DEVICE", "SUSPECTED_COMPROMISE", "OTHER"];

export const sfk = { state: ["second-factor", "state"] as const };

export async function fetchSecondFactorState(): Promise<SecondFactorState> {
  return unwrap(await getBrowserApi().GET("/api/v1/me/mfa"));
}

export async function startEnrolment(): Promise<SecondFactorEnrolment> {
  return unwrap(await getBrowserApi().POST("/api/v1/me/mfa/totp"));
}

/** Turns the factor on with its first code; resolves to the recovery codes, shown once. */
export async function confirmEnrolment(code: string): Promise<string[]> {
  return unwrap(await getBrowserApi().POST("/api/v1/me/mfa/totp/confirm", { body: { code } })).recoveryCodes;
}

/** Proves the factor for this session (step-up, or a session that has not proved it yet). */
export async function verifySession(code: string): Promise<void> {
  ensureOk(await getBrowserApi().POST("/api/v1/me/mfa/verify", { body: { code } }));
}

export async function disableSecondFactor(code: string): Promise<void> {
  ensureOk(await getBrowserApi().POST("/api/v1/me/mfa/disable", { body: { code } }));
}

export async function replaceRecoveryCodes(code: string): Promise<string[]> {
  return unwrap(await getBrowserApi().POST("/api/v1/me/mfa/recovery-codes", { body: { code } })).recoveryCodes;
}

/** A platform administrator removes another account's factor (no `Idempotency-Key`: a repeat is a harmless 409). */
export async function resetUserSecondFactor(userId: string, reasonCode: SecondFactorResetReason): Promise<void> {
  ensureOk(await getBrowserApi().POST("/api/v1/platform/users/{userId}/mfa/reset", { params: { path: { userId } }, body: { reasonCode } }));
}

/** The API's sentence for a failure, else the fallback. */
export function failureText(error: unknown, fallback: string): string {
  return error instanceof ApiRequestError ? (error.problem?.detail ?? fallback) : fallback;
}

/** The recovery codes as the person copies or prints them: one per line. */
export function recoveryCodesText(codes: readonly string[]): string {
  return codes.join("\n");
}
