/**
 * Clashes as the API reports them: from `POST .../entries/check` (`clashes`) and from a 409 `timetable.clash_*` answer
 * (the same list in the problem's `clashes` member). The screens only describe them; they never decide whether something
 * clashes (the database's unique indexes do, and the API answers the same question first).
 */
import { ApiRequestError } from "@/lib/api-error";
import type { Clash, Entry, UnavailableTeacher } from "./queries";

const KINDS = new Set<Clash["kind"]>(["CLASS", "TEACHER", "ROOM"]);

/** The stable codes of a clash answer. */
export const CLASH_CODES = ["timetable.clash_class", "timetable.clash_teacher", "timetable.clash_room"] as const;

export const isClashCode = (code: string | undefined): boolean => !!code && (CLASH_CODES as readonly string[]).includes(code);

/** Reads a list of clashes from untrusted JSON: entries of the wrong shape are dropped. */
export function parseClashes(value: unknown): Clash[] {
  if (!Array.isArray(value)) return [];
  const out: Clash[] = [];
  for (const item of value) {
    if (typeof item !== "object" || item === null) continue;
    const { kind, entryId, teacherId } = item as Record<string, unknown>;
    if (typeof entryId !== "string" || typeof kind !== "string" || !KINDS.has(kind as Clash["kind"])) continue;
    out.push({ kind: kind as Clash["kind"], entryId, ...(typeof teacherId === "string" ? { teacherId } : {}) });
  }
  return out;
}

/**
 * The clashes of a failed write: the `clashes` member of a 409 clash problem, else none. (A race that the database index
 * caught answers the same code without the list.)
 */
export function clashesOfError(error: unknown): Clash[] {
  if (!(error instanceof ApiRequestError) || !isClashCode(error.problem?.code)) return [];
  return parseClashes((error.problem as unknown as { clashes?: unknown }).clashes);
}

// --- teachers marked unavailable (M38 availability, U-66) ------------------------------------------------------------

/** The 409 of a write that puts a teacher into a period the school marked unavailable (overridable with an acknowledgement). */
export const UNAVAILABLE_CODE = "timetable.teacher_unavailable";

export const isUnavailableCode = (code: string | undefined): boolean => code === UNAVAILABLE_CODE;

/** Reads the teachers marked unavailable from untrusted JSON: entries of the wrong shape are dropped. */
export function parseUnavailable(value: unknown): UnavailableTeacher[] {
  if (!Array.isArray(value)) return [];
  const out: UnavailableTeacher[] = [];
  for (const item of value) {
    if (typeof item !== "object" || item === null) continue;
    const { teacherId, weekday, periodNo } = item as Record<string, unknown>;
    if (typeof teacherId !== "string" || typeof weekday !== "number") continue;
    out.push({ teacherId, weekday, ...(typeof periodNo === "number" ? { periodNo } : {}) });
  }
  return out;
}

/** The teachers of a refused write: the `unavailable` member of a 409 `timetable.teacher_unavailable`, else none. */
export function unavailableOfError(error: unknown): UnavailableTeacher[] {
  if (!(error instanceof ApiRequestError) || !isUnavailableCode(error.problem?.code)) return [];
  return parseUnavailable((error.problem as unknown as { unavailable?: unknown }).unavailable);
}

/**
 * What an acknowledgement was given for: the weekday, the period and the teachers of the lesson. It is remembered with this key,
 * so changing any of them asks again (nothing is overridden by accident).
 */
export function acknowledgementKey(form: { weekday: number; periodId: string; teachers: readonly { teacherId: string }[] }): string {
  return [form.weekday, form.periodId, ...form.teachers.map((t) => t.teacherId).filter(Boolean).sort()].join("|");
}

/** A clash with the lesson it collides with, looked up in the version's lessons. */
export interface ClashView {
  kind: Clash["kind"];
  entryId: string;
  teacherId?: string;
  /** Absent when the version no longer holds the lesson (it was just moved). */
  entry?: Entry;
}

export function describeClashes(clashes: readonly Clash[], entries: readonly Entry[]): ClashView[] {
  const byId = new Map(entries.map((e) => [e.id, e]));
  return clashes.map((c) => ({ ...c, entry: byId.get(c.entryId) }));
}

/** How many clashes of each kind, for a one-line summary. */
export function clashCounts(clashes: readonly Clash[]): Record<Clash["kind"], number> {
  const counts = { CLASS: 0, TEACHER: 0, ROOM: 0 };
  for (const c of clashes) counts[c.kind]++;
  return counts;
}
