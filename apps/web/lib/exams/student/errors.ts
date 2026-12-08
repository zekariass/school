import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";

import type { SaveFailure } from "./autosave";

/**
 * What an exam call's failure means. The API's own sentence is always what the student reads (`problem.detail`); the codes
 * only decide what the screen does next.
 */
const codeOf = (error: unknown): string | undefined => (error instanceof ApiRequestError ? error.problem?.code : undefined);
const statusOf = (error: unknown): number | undefined => (error instanceof ApiRequestError ? error.status : undefined);

/** 403 `exam.feature_disabled` or `grading.feature_disabled`: the school has not switched exams on. */
export const isExamsOff = (error: unknown): boolean => statusOf(error) === 403 && (codeOf(error) === "exam.feature_disabled" || codeOf(error) === "grading.feature_disabled");

/** 404: not (or no longer) this student's exam. */
export const isExamGone = (error: unknown): boolean => statusOf(error) === 404;

/** 409 `exam.attempt_closed` (time over or handed in) and `exam.closed` (the window is over). */
export const isAttemptClosed = (error: unknown): boolean => statusOf(error) === 409 && (codeOf(error) === "exam.attempt_closed" || codeOf(error) === "exam.closed");

/** 409 `exam.device_changed`: another tab or device took the attempt. */
export const isDeviceChanged = (error: unknown): boolean => statusOf(error) === 409 && codeOf(error) === "exam.device_changed";

/**
 * A 401 the web server could not renew: nobody is signed in at the moment. Nothing was done with the request, and the same
 * student may sign in again.
 */
export const isSignedOut = (error: unknown): boolean => statusOf(error) === 401;

/**
 * Whoever is signed in now is not the student of this attempt: the request named it and was refused (409
 * `exam.attempt_changed`), or they have no attempt at all where a page of this one was asked for.
 */
export const isAttemptChanged = (error: unknown): boolean =>
  (statusOf(error) === 409 && codeOf(error) === "exam.attempt_changed") || (statusOf(error) === 404 && codeOf(error) === "exam.attempt_not_found");

/** 403 `exam.access_code_invalid`. */
export const isAccessCodeInvalid = (error: unknown): boolean => statusOf(error) === 403 && codeOf(error) === "exam.access_code_invalid";

/** Seconds to wait after a 429 (too many wrong access codes). */
export const retryAfterSeconds = (error: unknown): number | undefined =>
  error instanceof ApiRequestError && error.status === 429 ? Math.max(1, error.retryAfter ?? 60) : undefined;

/**
 * No definitive answer: the connection dropped or timed out, or something between answered for the school. The request may have
 * been carried out, so a screen must say that it could not be confirmed, never that nothing happened.
 */
export function isUnconfirmed(error: unknown): boolean {
  const status = statusOf(error);
  if (status === undefined) return true;
  return status === 408 || (status >= 500 && codeOf(error) !== "rate_limit.unavailable");
}

/** What a failed save (or the read after a replay) means. */
export function classifySaveFailure(error: unknown, fallback: string): SaveFailure {
  const status = statusOf(error);
  if (status === undefined) return { kind: "retry" };
  if (isSignedOut(error)) return { kind: "signedOut" };
  if (isAttemptChanged(error)) return { kind: "changed" };
  if (isExamGone(error)) return { kind: "closed", unavailable: true };
  if (isAttemptClosed(error)) return { kind: "closed" };
  if (isDeviceChanged(error)) return { kind: "device" };
  const after = error instanceof ApiRequestError ? error.retryAfter : undefined;
  if (status === 429 || status >= 500) return { kind: "retry", ...(after !== undefined ? { afterMs: Math.max(1, after) * 1000 } : {}) };
  if (status === 408 || status === 425) return { kind: "retry" };
  // 403 `exam.network_not_allowed` and anything else: the API's sentence, kept until the student changes something or retries.
  return { kind: "rejected", message: errorMessage(error, fallback) };
}
