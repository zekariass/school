import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult } from "./types";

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

/** One subject with its published period lines and results: the unit the subject and term views show. */
export interface SubjectSection {
  /** The subject's id, or "" for a result of no subject. */
  key: string;
  name: string | undefined;
  lines: FamilyPeriodGrade[];
  results: FamilyResult[];
}

/** Subjects in the order their results first appear; a subject with a period line but no result still gets its section, after the others. */
export function subjectSections(results: readonly FamilyResult[], lines: readonly FamilyPeriodGrade[]): SubjectSection[] {
  const groups = bySubject(results);
  const onlyLines = bySubject(lines.filter((l) => !groups.some((g) => g.key === l.subjectId)));
  return [
    ...groups.map((g) => ({ key: g.key, name: g.name, lines: periodLinesOf(lines, g.key), results: g.items })),
    ...onlyLines.map((g) => ({ key: g.key, name: g.name, lines: periodLinesOf(lines, g.key), results: [] as FamilyResult[] })),
  ];
}

/** Everything published for one academic period (term). `key` is the period's id, or "" for results that belong to none. */
export interface TermGroup {
  key: string;
  name: string | undefined;
  overall: FamilyPeriodResult[];
  lines: FamilyPeriodGrade[];
  results: FamilyResult[];
  /** The newest publication in the group (an ISO instant), for ordering. */
  latest: string;
}

/**
 * Groups what was published by academic period, newest publication first, results of no period last. Nothing is summed or ranked
 * here: the period's own result and lines arrive exactly as the API sent them.
 */
export function byTerm(results: readonly FamilyResult[], lines: readonly FamilyPeriodGrade[], overall: readonly FamilyPeriodResult[]): TermGroup[] {
  const groups = new Map<string, TermGroup>();
  const at = (key: string): TermGroup => {
    let group = groups.get(key);
    if (!group) {
      group = { key, name: undefined, overall: [], lines: [], results: [], latest: "" };
      groups.set(key, group);
    }
    return group;
  };
  const touch = (group: TermGroup, publishedAt: string, name?: string) => {
    if (publishedAt > group.latest) group.latest = publishedAt;
    if (!group.name && name) group.name = name;
  };
  for (const o of overall) {
    const g = at(o.academicPeriodId);
    g.overall.push(o);
    touch(g, o.publishedAt, o.periodName);
  }
  for (const l of lines) {
    const g = at(l.academicPeriodId);
    g.lines.push(l);
    touch(g, l.publishedAt, l.periodName);
  }
  for (const r of results) {
    const g = at(r.academicPeriodId ?? "");
    g.results.push(r);
    touch(g, r.publishedAt);
  }
  return [...groups.values()].sort((a, b) => Number(a.key === "") - Number(b.key === "") || (a.latest < b.latest ? 1 : a.latest > b.latest ? -1 : 0));
}

/** All results, newest publication first (the order of the "Latest" view). */
export function newestFirst(results: readonly FamilyResult[]): FamilyResult[] {
  return [...results].sort((a, b) => (a.publishedAt < b.publishedAt ? 1 : a.publishedAt > b.publishedAt ? -1 : 0));
}
