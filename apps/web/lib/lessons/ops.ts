/**
 * Small pure helpers of the console's lesson screens (M46w): the beginning of an id (a row names a booking and a tutor by it,
 * never by a name), and which actions a booking's status allows to platform operations. The API checks every action again
 * (a refusal such as `tutoring.own_lesson` is shown as it is).
 */
import type { BookingStatus } from "./types";

/** The first eight characters of an id: enough to tell rows apart, never enough to be a link to somebody. */
export function shortId(id: string | undefined): string {
  return id ? id.slice(0, 8) : "";
}

export interface OpsActions {
  /** Cancel a paid lesson that has not ended (a full refund). */
  cancel: boolean;
  /** Refund a completed lesson (the earning is reversed). */
  refund: boolean;
  /** Decide a dispute. */
  decide: boolean;
}

/** What platform operations may try on a booking in this status (the API answers 409 `tutoring.invalid_state` otherwise). */
export function opsActionsFor(status: BookingStatus | undefined): OpsActions {
  return {
    cancel: status === "CONFIRMED" || status === "IN_PROGRESS",
    refund: status === "COMPLETED",
    decide: status === "DISPUTED",
  };
}
