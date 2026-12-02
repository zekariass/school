/**
 * Clashes as the API reports them: from `POST .../entries/check` (`clashes`) and from a 409 `timetable.clash_*` answer
 * (the same list in the problem's `clashes` member). The screens only describe them; they never decide whether something
 * clashes (the database's unique indexes do, and the API answers the same question first).
 */
import { ApiRequestError } from "@/lib/api-error";
import type { Clash, Entry } from "./queries";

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
