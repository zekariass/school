/**
 * The coverage view: periods placed against the weekly periods each class needs (`subject_period_requirements`). The API
 * computes every row (`status`, `complete`, the flags); this only summarises them for the tiles and orders the classes so the
 * ones that still need work come first.
 */
import type { ClassCoverage, CoverageRow } from "./queries";

export type Issue = "SHORT" | "EXTRA" | "OVER_MAX_PER_DAY" | "DOUBLE_MISSING";

/** What is wrong with one subject of a class, from the API's own flags. */
export function rowIssues(row: CoverageRow): Issue[] {
  const issues: Issue[] = [];
  if (row.status === "SHORT") issues.push("SHORT");
  if (row.status === "EXTRA") issues.push("EXTRA");
  if (row.overMaxPerDay) issues.push("OVER_MAX_PER_DAY");
  if (row.doubleMissing) issues.push("DOUBLE_MISSING");
  return issues;
}

/** Periods still to place for a subject (never negative). */
export const missingPeriods = (row: Pick<CoverageRow, "required" | "placed">): number => Math.max(0, row.required - row.placed);

export interface CoverageSummary {
  classes: number;
  complete: number;
  incomplete: number;
  /** Subjects (over all classes) with fewer periods than required. */
  shortSubjects: number;
  /** Subjects with periods that no requirement asks for, or more than it asks for. */
  extraSubjects: number;
  /** Lessons placed without a teacher. */
  lessonsWithoutTeacher: number;
  /** Periods still to place, over all classes. */
  periodsMissing: number;
}

export function summarizeCoverage(rows: readonly ClassCoverage[]): CoverageSummary {
  const summary: CoverageSummary = { classes: rows.length, complete: 0, incomplete: 0, shortSubjects: 0, extraSubjects: 0, lessonsWithoutTeacher: 0, periodsMissing: 0 };
  for (const row of rows) {
    if (row.complete) summary.complete++;
    else summary.incomplete++;
    summary.lessonsWithoutTeacher += row.lessonsWithoutTeacher;
    for (const subject of row.subjects) {
      if (subject.status === "SHORT") summary.shortSubjects++;
      if (subject.status === "EXTRA") summary.extraSubjects++;
      summary.periodsMissing += missingPeriods(subject);
    }
  }
  return summary;
}

/** Classes that are not complete first, then by name; the input is not changed. */
export function incompleteFirst(rows: readonly ClassCoverage[]): ClassCoverage[] {
  return [...rows].sort((a, b) => Number(a.complete) - Number(b.complete) || (a.className ?? "").localeCompare(b.className ?? "") || a.classId.localeCompare(b.classId));
}

/** True when every class is complete (the screen then says it is ready to publish; the API still decides). */
export const allComplete = (rows: readonly ClassCoverage[]): boolean => rows.length > 0 && rows.every((r) => r.complete);
