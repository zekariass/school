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

// --- moving a lesson (operations, `platform.tutoring.manage`) -----------------------------------------------------------------

/** The API's closed list of reasons for moving a lesson (`TutoringRescheduleReason`); never text. */
export const RESCHEDULE_REASONS = ["TUTOR_ASKED", "FAMILY_ASKED", "SCHEDULING_ERROR", "PROVIDER_OUTAGE", "OTHER"] as const;
export type RescheduleReasonCode = (typeof RESCHEDULE_REASONS)[number];

/** How many times operations may move one lesson (the API refuses a sixth: 409 `tutoring.reschedule_limit`). */
export const MAX_RESCHEDULES = 5;

/**
 * Whether the Move button is offered: a CONFIRMED lesson that has not started and has been moved fewer than five times. Only a hint to save
 * a round trip: the API checks all of it again (state, own lesson, started or entered, the limit) and its refusal is shown in the dialog.
 */
export function canReschedule(booking: { status?: string | undefined; startsAt?: string | undefined; rescheduleCount?: number | undefined }, now: Date): boolean {
  if (booking.status !== "CONFIRMED") return false;
  if ((booking.rescheduleCount ?? 0) >= MAX_RESCHEDULES) return false;
  const start = booking.startsAt ? Date.parse(booking.startsAt) : Number.NaN;
  return !Number.isNaN(start) && start > now.getTime();
}

/** The length of a lesson in whole minutes, or null when its times are missing or not a whole number of minutes. */
export function lengthOf(booking: { startsAt?: string | undefined; endsAt?: string | undefined }): number | null {
  const start = booking.startsAt ? Date.parse(booking.startsAt) : Number.NaN;
  const end = booking.endsAt ? Date.parse(booking.endsAt) : Number.NaN;
  if (Number.isNaN(start) || Number.isNaN(end) || end <= start) return null;
  const minutes = (end - start) / 60_000;
  return Number.isInteger(minutes) ? minutes : null;
}

export type RescheduleCheck = { ok: true; body: { startsAt: string; durationMinutes: number } } | { ok: false; reason: "invalid" | "past" | "same" | "length" };

/**
 * The request of a move from the start picked on the wall clock of `timeZone` (the display place's, never the browser's): the instant in
 * UTC and the lesson's own length (a move never changes it). The API still decides whether the time is one the tutor offers and free.
 */
export function checkReschedule(
  local: string,
  timeZone: string,
  booking: { startsAt?: string | undefined; endsAt?: string | undefined },
  now: Date,
  toInstant: (local: string, zone: string) => Date | null,
): RescheduleCheck {
  const minutes = lengthOf(booking);
  if (minutes === null) return { ok: false, reason: "length" };
  const instant = toInstant(local, timeZone);
  if (!instant) return { ok: false, reason: "invalid" };
  if (instant.getTime() <= now.getTime()) return { ok: false, reason: "past" };
  if (booking.startsAt && instant.getTime() === Date.parse(booking.startsAt)) return { ok: false, reason: "same" };
  return { ok: true, body: { startsAt: instant.toISOString(), durationMinutes: minutes } };
}
