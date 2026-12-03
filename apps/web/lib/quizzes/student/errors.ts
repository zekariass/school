import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import type { SaveFailure } from "./autosave";

const code = (error: unknown): string | undefined => (error instanceof ApiRequestError ? error.problem?.code : undefined);

/** What a failed save means: try again later, the attempt is over, or the API refused this content. */
export function classifySaveFailure(error: unknown, fallback: string): SaveFailure {
  if (!(error instanceof ApiRequestError) || error.status === undefined) return { kind: "retry" };
  if (code(error) === "quiz.attempt_closed" || error.status === 404) return { kind: "closed" };
  if (error.status === 429) return { kind: "retry", ...(error.retryAfter !== undefined ? { afterMs: Math.max(1, error.retryAfter) * 1000 } : {}) };
  // An expired session is renewed on the way; a server fault passes.
  if (error.status === 401 || error.status === 408 || error.status >= 500) return { kind: "retry" };
  return { kind: "rejected", message: errorMessage(error, fallback) };
}

export const isQuizOff = (error: unknown): boolean => error instanceof ApiRequestError && error.status === 403 && code(error) === "grading.feature_disabled";
