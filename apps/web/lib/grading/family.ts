import type { FamilyPeriodGrade, FamilyResult } from "./types";

/**
 * What a student or a guardian reads: published results and published period lines exactly as the API sent them. Grouping
 * here is for layout only: nothing is filtered, summed, averaged or ranked (the API sends no classmate's mark, average or rank,
 * and the screen invents none).
 */

export interface SubjectGroup<T> {
  /** The subject's id, or "" for a result of no subject. */
  key: string;
  name: string | undefined;
  items: T[];
}

/** Groups by subject in the order the subjects first appear (results come newest publication first, so this is "most recent subject first"). */
export function bySubject<T extends { subjectId?: string; subjectName?: string }>(items: readonly T[]): SubjectGroup<T>[] {
  const groups = new Map<string, SubjectGroup<T>>();
  for (const item of items) {
    const key = item.subjectId ?? "";
    const group = groups.get(key) ?? { key, name: item.subjectName, items: [] };
    group.items.push(item);
    groups.set(key, group);
  }
  return [...groups.values()];
}

/** Results with their period lines of the same subject beside them, for one school and child. */
export function periodLinesOf(grades: readonly FamilyPeriodGrade[], subjectId: string): FamilyPeriodGrade[] {
  return grades.filter((g) => g.subjectId === subjectId);
}

/** Merges the pages of a family's results list, dropping a result that appears on two pages. */
export function mergeResults(pages: readonly { items: FamilyResult[] }[] | undefined): FamilyResult[] {
  const seen = new Set<string>();
  const out: FamilyResult[] = [];
  for (const page of pages ?? [])
    for (const item of page.items) {
      if (seen.has(item.assessmentId)) continue;
      seen.add(item.assessmentId);
      out.push(item);
    }
  return out;
}

/** The kinds of mark a result can be, for the line that shows it. */
export type ResultKind = "absent" | "excused" | "score" | "none";

export function resultKind(r: Pick<FamilyResult, "absent" | "excused" | "score">): ResultKind {
  if (r.absent) return "absent";
  if (r.excused) return "excused";
  return r.score === undefined || r.score === null ? "none" : "score";
}
