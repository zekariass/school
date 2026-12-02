import type { GradingResult, ResultEntry, ResultOutcome, RubricScoreEntry } from "./types";
import { MAX_ENTRIES_PER_CALL } from "./queries";

/**
 * Pure logic of one cell of the gradebook: what a teacher types, what is sent and what comes back. Nothing here knows the
 * assessment's maximum or any subject limit: those belong to the API, which answers each entry on its own (a score out of range
 * is a REJECTED outcome with a code, shown next to the cell).
 */

/** The letters a teacher types for "absent" and "excused" (a legend on the grid says so). */
export const ABSENT_KEY = "A";
export const EXCUSED_KEY = "E";

export type Parsed =
  | { kind: "blank" }
  | { kind: "score"; score: number }
  | { kind: "absent" }
  | { kind: "excused" }
  | { kind: "invalid"; problem: "notNumber" | "tooManyDecimals" | "negative" | "rubricOnly" };

/** At most two decimals, as the API takes them (a comma is accepted for the decimal point). */
export function parseCell(text: string, options: { rubric?: boolean } = {}): Parsed {
  const value = text.trim();
  if (value === "") return { kind: "blank" };
  const upper = value.toUpperCase();
  if (upper === ABSENT_KEY || upper === "ABS") return { kind: "absent" };
  if (upper === EXCUSED_KEY || upper === "EXC") return { kind: "excused" };
  if (!/^[+-]?(\d+([.,]\d*)?|[.,]\d+)$/.test(value)) return { kind: "invalid", problem: "notNumber" };
  const number = Number(value.replace(",", "."));
  if (!Number.isFinite(number)) return { kind: "invalid", problem: "notNumber" };
  if (number < 0) return { kind: "invalid", problem: "negative" };
  if (decimalsOf(value) > 2) return { kind: "invalid", problem: "tooManyDecimals" };
  if (options.rubric) return { kind: "invalid", problem: "rubricOnly" };
  return { kind: "score", score: number };
}

function decimalsOf(value: string): number {
  const point = value.search(/[.,]/);
  return point < 0 ? 0 : value.length - point - 1;
}

/** A score for the grid: no trailing zeros, at most two decimals. */
export function formatScore(score: number): string {
  return String(Math.round(score * 100) / 100);
}

/** What a stored result looks like in its cell. */
export function cellText(result: Pick<GradingResult, "absent" | "excused" | "score"> | undefined): string {
  if (!result) return "";
  if (result.absent) return ABSENT_KEY;
  if (result.excused) return EXCUSED_KEY;
  return result.score === undefined || result.score === null ? "" : formatScore(result.score);
}

/** What is typed (or chosen in the rubric picker) for one cell and not yet saved. */
export interface Draft {
  text: string;
  /** The rubric levels chosen in the picker (a rubric assessment only). */
  rubricScores?: RubricScoreEntry[];
  /** The teacher's note to the student; absent = unchanged, empty = cleared. */
  feedback?: string;
}

export const cellKey = (assessmentId: string, studentId: string): string => `${assessmentId}:${studentId}`;

/** True when the draft says something other than what is stored. */
export function isDirty(draft: Draft | undefined, base: GradingResult | undefined): boolean {
  if (!draft) return false;
  if (draft.rubricScores !== undefined || draft.feedback !== undefined) return true;
  return normalize(draft.text) !== normalize(cellText(base));
}

function normalize(text: string): string {
  const parsed = parseCell(text);
  return parsed.kind === "score" ? formatScore(parsed.score) : parsed.kind === "absent" ? ABSENT_KEY : parsed.kind === "excused" ? EXCUSED_KEY : parsed.kind === "blank" ? "" : text.trim();
}

/** The result that is current for a cell: the one with the higher version (what we last saved or were told, or what a refetch brought). */
export function newer(a: GradingResult | undefined, b: GradingResult | undefined): GradingResult | undefined {
  if (!a) return b;
  if (!b) return a;
  return a.version >= b.version ? a : b;
}

export type BuiltEntry = { ok: true; entry: ResultEntry } | { ok: false; problem: "notNumber" | "tooManyDecimals" | "negative" | "rubricOnly" | "rubricIncomplete" };

/**
 * The entry that carries one draft: the full state of the result, with the version the editor saw (so a result that changed
 * since is a CONFLICT and nothing is overwritten). A blank cell over a stored result clears it; a blank cell over nothing is
 * not sent at all (the caller drops it). With a rubric the score is never sent: the API computes it from the levels.
 */
export function buildEntry(studentId: string, draft: Draft, base: GradingResult | undefined, options: { rubric?: boolean } = {}): BuiltEntry | null {
  const parsed = parseCell(draft.text, options);
  const expectedVersion = base?.version;
  const common = { studentId, ...(expectedVersion !== undefined ? { expectedVersion } : {}), ...(draft.feedback !== undefined ? { feedback: draft.feedback } : {}) };
  // With a rubric the levels chosen in the picker are the whole mark: the API computes the score from them.
  if (draft.rubricScores && options.rubric) return { ok: true, entry: { ...common, rubricScores: draft.rubricScores } };
  if (parsed.kind === "invalid") return { ok: false, problem: parsed.problem };
  if (parsed.kind === "blank") {
    if (!base && draft.feedback === undefined) return null;
    return { ok: true, entry: { ...common } };
  }
  if (parsed.kind === "absent") return { ok: true, entry: { ...common, absent: true } };
  if (parsed.kind === "excused") return { ok: true, entry: { ...common, excused: true } };
  return { ok: true, entry: { ...common, score: parsed.score } };
}

/** The entries of one save, in groups of at most 200 (the API's limit per call). */
export function inBatches<T>(entries: readonly T[], size = MAX_ENTRIES_PER_CALL): T[][] {
  const out: T[][] = [];
  for (let i = 0; i < entries.length; i += size) out.push(entries.slice(i, i + size));
  return out;
}

/** What the grid shows beside a cell after a save. */
export type CellStatus =
  | { kind: "saved" }
  | { kind: "unchanged" }
  | { kind: "conflict"; theirs: GradingResult | undefined }
  | { kind: "rejected"; code: string | undefined }
  /** Typed text the grid refused to send (not a number, too many decimals): shown at once, nothing reached the API. */
  | { kind: "invalid"; problem: "notNumber" | "tooManyDecimals" | "negative" | "rubricOnly" | "rubricIncomplete" };

export function statusOf(outcome: Pick<ResultOutcome, "outcome" | "result" | "code">): CellStatus {
  switch (outcome.outcome) {
    case "SAVED":
      return { kind: "saved" };
    case "UNCHANGED":
      return { kind: "unchanged" };
    case "CONFLICT":
      return { kind: "conflict", theirs: outcome.result };
    default:
      return { kind: "rejected", code: outcome.code };
  }
}

/** The message key (under `school.grading.grid.rejected.`) for a REJECTED code of the API; unknown codes get the generic one. */
export function rejectionKey(code: string | undefined): "scoreOutOfRange" | "scoreInvalid" | "studentNotInClass" | "resultInvalid" | "rubricScoreInvalid" | "other" {
  switch (code) {
    case "grading.score_out_of_range":
      return "scoreOutOfRange";
    case "grading.score_invalid":
      return "scoreInvalid";
    case "grading.student_not_in_class":
      return "studentNotInClass";
    case "grading.result_invalid":
      return "resultInvalid";
    case "grading.rubric_score_invalid":
      return "rubricScoreInvalid";
    default:
      return "other";
  }
}

/** The state of the grid after the API answered: what each cell stores now, what is still to settle. */
export interface GridState {
  /** Results as the last answer of the API left them, by cell. */
  stored: Readonly<Record<string, GradingResult>>;
  drafts: Readonly<Record<string, Draft>>;
  status: Readonly<Record<string, CellStatus>>;
}

/**
 * Folds the API's per-entry answers into the grid: SAVED and UNCHANGED store the answered result and drop the draft; a CONFLICT
 * keeps the draft (and remembers the other result so the teacher can keep theirs or use mine); a REJECTED entry keeps the draft
 * and its code. Cells the answer does not name are left as they were.
 */
export function applyOutcomes(state: GridState, assessmentId: string, outcomes: readonly ResultOutcome[]): GridState {
  const stored = { ...state.stored };
  const drafts = { ...state.drafts };
  const status = { ...state.status };
  for (const outcome of outcomes) {
    const key = cellKey(assessmentId, outcome.studentId);
    const next = statusOf(outcome);
    status[key] = next;
    if (next.kind === "saved" || next.kind === "unchanged") {
      if (outcome.result) stored[key] = outcome.result;
      delete drafts[key];
    }
  }
  return { stored, drafts, status };
}

/** "Keep theirs": the other result becomes the stored one and my draft is dropped. */
export function keepTheirs(state: GridState, key: string): GridState {
  const status = { ...state.status };
  const drafts = { ...state.drafts };
  const stored = { ...state.stored };
  const current = status[key];
  if (current?.kind === "conflict" && current.theirs) stored[key] = current.theirs;
  delete status[key];
  delete drafts[key];
  return { stored, drafts, status };
}

/** "Use mine" (`keepMine`): the other result becomes the base (so the next save carries its version) and my draft stays to be saved. */
export function keepMine(state: GridState, key: string): GridState {
  const status = { ...state.status };
  const stored = { ...state.stored };
  const current = status[key];
  if (current?.kind === "conflict" && current.theirs) stored[key] = current.theirs;
  delete status[key];
  return { stored, drafts: state.drafts, status };
}

/** Counts for the line under the grid. */
export function tally(status: Readonly<Record<string, CellStatus>>): { saved: number; unchanged: number; conflicts: number; rejected: number } {
  const out = { saved: 0, unchanged: 0, conflicts: 0, rejected: 0 };
  for (const s of Object.values(status)) {
    if (s.kind === "saved") out.saved++;
    else if (s.kind === "unchanged") out.unchanged++;
    else if (s.kind === "conflict") out.conflicts++;
    else out.rejected++;
  }
  return out;
}
