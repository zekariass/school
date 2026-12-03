import type { GradebookStudent, PeriodGrade } from "./types";

/** Pure helpers of the period grades table (computed from the weights, the teacher's override with a reason). */

/** A percentage from 0 to 100 with at most two decimals, typed with a point or a comma; null when it is not one. */
export function parseOverride(text: string): number | null {
  const value = text.trim();
  if (!/^\d+([.,]\d{1,2})?$|^[.,]\d{1,2}$/.test(value)) return null;
  const number = Number(value.replace(",", "."));
  return Number.isFinite(number) && number >= 0 && number <= 100 ? number : null;
}

export interface PeriodRow {
  student: GradebookStudent;
  grade: PeriodGrade | undefined;
}

/** One row per student of the class, in the class's order, with the line the API has for them (none until computed). */
export function periodRows(students: readonly GradebookStudent[], grades: readonly PeriodGrade[]): PeriodRow[] {
  const byStudent = new Map(grades.map((g) => [g.studentId, g] as const));
  return students.map((student) => ({ student, grade: byStudent.get(student.studentId) }));
}

/** Where the lines of a subject and period stand: not computed, a draft, or published (the API's `status` of each line). */
export type PeriodState = "none" | "draft" | "published" | "mixed";

export function periodState(grades: readonly Pick<PeriodGrade, "status">[]): PeriodState {
  if (grades.length === 0) return "none";
  const published = grades.filter((g) => g.status === "PUBLISHED").length;
  if (published === 0) return "draft";
  return published === grades.length ? "published" : "mixed";
}

/** True when the teacher's override is what counts for the line. */
export const isOverridden = (g: Pick<PeriodGrade, "finalScore">): boolean => g.finalScore !== undefined && g.finalScore !== null;
