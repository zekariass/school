import { ApiRequestError } from "@/lib/api-error";

/**
 * Whether "Try again" can help after a failed certificate read: a network failure, a server error, a timeout or a rate limit.
 * A refusal or a missing certificate (any other 4xx: not allowed, not found, family printing off) stays what it is, so the
 * page shows the API's sentence without a button that would only ask again.
 */
export function mayRetry(error: unknown): boolean {
  if (!(error instanceof ApiRequestError) || error.status === undefined) return true;
  return error.status >= 500 || error.status === 408 || error.status === 429;
}
