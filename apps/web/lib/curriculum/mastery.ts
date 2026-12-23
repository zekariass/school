import { MASTERY_LEVELS, type Evidence, type Mastery, type MasteryLevel } from "./types";

/**
 * Mastery is a teacher's decision about a child (never automatic: evidence is not mastery). This file is the pure side of
 * the screens: the order of the five levels, how a level is drawn, who is offered the "record" button, and the
 * percentage of an evidence score. Policy stays with the API: it refuses everybody who may not decide, with one sentence.
 */
export function levelIndex(level: string): number {
  const index = (MASTERY_LEVELS as readonly string[]).indexOf(level);
  return index < 0 ? 0 : index;
}

export function isMasteryLevel(value: string): value is MasteryLevel {
  return (MASTERY_LEVELS as readonly string[]).includes(value);
}

/** How many of the five steps are filled for a level (NOT_STARTED has none). Drawn as steps and always said in words. */
export function filledSteps(level: string): number {
  return levelIndex(level);
}

/** A class the API says the person may record mastery in (`masteryScopes` of the school's curriculum capabilities). */
export interface MasteryScope {
  classId: string;
  subjectIds: readonly string[];
}

/**
 * Whether to offer the "record a level" action on a class page: only when the API's capabilities (`canRecordMastery`,
 * `masteryScopes`: the rule the write endpoint enforces, computed by the same code) list the class with at least one subject the
 * person may decide for. Nothing is offered until the API answered; the API still decides each record (the student, the
 * objective's subject) with `curriculum.mastery_denied`.
 */
export function canOfferMastery(
  capabilities: { canRecordMastery: boolean; masteryScopes: readonly MasteryScope[] } | undefined,
  classId: string | undefined,
): boolean {
  if (!capabilities?.canRecordMastery || classId === undefined) return false;
  return capabilities.masteryScopes.some((scope) => scope.classId === classId && scope.subjectIds.length > 0);
}

/** The tab exists for the class's teachers (assistants read), where the school has the curriculum on. */
export function canOpenMasteryTab(membership: string | null | undefined, curriculumEnabled: boolean): boolean {
  return curriculumEnabled && membership === "TEACHER";
}

/** An evidence score is 0 to 1 (absent for a portfolio item); shown as a whole percentage. */
export function scorePercent(score: number | null | undefined): number | null {
  if (score === null || score === undefined || !Number.isFinite(score)) return null;
  return Math.round(Math.min(1, Math.max(0, score)) * 100);
}

/** How many of the listed decisions are at each level (a count of what is on screen, not of the whole record). */
export function levelCounts(items: readonly Pick<Mastery, "level">[]): Record<MasteryLevel, number> {
  const out = Object.fromEntries(MASTERY_LEVELS.map((l) => [l, 0])) as Record<MasteryLevel, number>;
  for (const item of items) if (isMasteryLevel(item.level)) out[item.level] += 1;
  return out;
}

/** Evidence is shown newest first as the API sends it; this only guards against a repeated row after paging. */
export function dedupe<T extends { id: string }>(rows: readonly T[]): T[] {
  const seen = new Set<string>();
  return rows.filter((row) => (seen.has(row.id) ? false : (seen.add(row.id), true)));
}

export type EvidenceRow = Evidence;

/** The basis note is only ever shown when the API sent it (staff); it is never filled in or guessed. */
export function hasBasisNote(item: Pick<Mastery, "basisNote">): boolean {
  return typeof item.basisNote === "string" && item.basisNote.trim() !== "";
}

/** The trimmed note for a request: empty becomes absent. */
export function cleanNote(note: string): string | undefined {
  const trimmed = note.trim();
  return trimmed === "" ? undefined : trimmed;
}
