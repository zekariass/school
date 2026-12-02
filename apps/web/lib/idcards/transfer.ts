import type { components } from "@school/api-client";

/**
 * The transferred status (M35 web, D39), pure parts. Marking a student transferred is a status and nothing more: the day
 * the student left, no destination, request or package. The API ends the class memberships, revokes the login codes,
 * the attendance credential and the cards, and tells the guardians with the school's name only.
 */

type S = components["schemas"];

export type MarkTransferredBody = S["MarkTransferredRequest"];

const ISO = /^\d{4}-\d{2}-\d{2}$/;

/** `ok` with the day to send (nothing means "today in the school's zone", the API's default), or why the day is refused. */
export type LeftOn = { ok: true; leftOn: string | undefined } | { ok: false; error: "invalid" | "future" | "beforeAdmission" };

/**
 * Checks the day left against the school's own today (never the browser's) and the admission day (`YYYY-MM-DD` strings
 * compare as dates). The API checks again (400 `student.invalid_left_date`).
 */
export function parseLeftOn(text: string, today: string, admissionOn?: string | null): LeftOn {
  const day = text.trim();
  if (day === "") return { ok: true, leftOn: undefined };
  if (!ISO.test(day) || Number.isNaN(Date.parse(`${day}T00:00:00Z`))) return { ok: false, error: "invalid" };
  if (day > today) return { ok: false, error: "future" };
  if (admissionOn && day < admissionOn) return { ok: false, error: "beforeAdmission" };
  return { ok: true, leftOn: day };
}

export const markTransferredBody = (leftOn: string | undefined): MarkTransferredBody => (leftOn ? { leftOn } : {});

/** The statuses an enrolment can be transferred from (the API answers 409 `student.not_enrolled` for the others). */
const TRANSFERABLE = new Set(["ACTIVE", "PENDING"]);

export interface TransferAccess {
  canMark: boolean;
  canReinstate: boolean;
}

/**
 * Which of the two buttons the student page shows: only for holders of `school.students.manage` who see the student's full
 * record. Mark: an ACTIVE or PENDING student. Reinstate: a TRANSFERRED one.
 */
export function transferAccess(student: { status?: string; accessLevel: string }, permissions: ReadonlySet<string>): TransferAccess {
  const allowed = permissions.has("school.students.manage") && student.accessLevel === "FULL";
  return {
    canMark: allowed && !!student.status && TRANSFERABLE.has(student.status),
    canReinstate: allowed && student.status === "TRANSFERRED",
  };
}

/** A student who has left (withdrawn or transferred): no new codes, passwords or cards are offered. */
export const hasLeft = (status: string | undefined): boolean => status === "WITHDRAWN" || status === "TRANSFERRED";
