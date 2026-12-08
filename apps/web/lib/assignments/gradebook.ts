import { buildEntry, cellText, isDirty, type Draft } from "@/lib/grading/entry";
import { parseDecimal } from "@/lib/grading/form";
import type { Assessment, GradebookStudent, GradingResult, ResultEntry } from "@/lib/grading/types";
import type { Assignment, AssignmentGroup, GradebookLinkRequest, GroupMarkRequest } from "./types";

/**
 * Pure logic of "this assignment counts in the gradebook": what the dialog sends, which existing assessments it offers and what
 * the score entry sends. It decides nothing about access, locks or publication: those are the API's, and its sentence is shown.
 */

export interface LinkFormState {
  /** An existing assessment of the class; "" makes a new one. */
  assessmentId: string;
  subjectId: string;
  academicPeriodId: string;
  maxScore: string;
  weight: string;
}

export type LinkProblem = "maxRequired" | "maxInvalid" | "weightInvalid";

export function linkForm(assignment: Pick<Assignment, "subjectId" | "academicPeriodId">, assessment?: Assessment): LinkFormState {
  return {
    assessmentId: "",
    subjectId: assessment?.subjectId ?? assignment.subjectId ?? "",
    academicPeriodId: assessment?.academicPeriodId ?? assignment.academicPeriodId ?? "",
    maxScore: assessment?.maxScore === undefined ? "" : String(assessment.maxScore),
    weight: assessment?.weight === undefined ? "" : String(assessment.weight),
  };
}

export function linkProblems(state: LinkFormState): LinkProblem[] {
  if (state.assessmentId) return [];
  const out: LinkProblem[] = [];
  if (state.maxScore.trim() === "") out.push("maxRequired");
  else if (!(parseDecimal(state.maxScore) ?? 0)) out.push("maxInvalid");
  const weight = parseDecimal(state.weight);
  if (state.weight.trim() !== "" && (weight === null || weight > 100)) out.push("weightInvalid");
  return out;
}

/** What is sent: only the assessment when an existing one is chosen; else the new one's facts, or what changed on the linked one. */
export function linkBody(state: LinkFormState, current?: Assessment): GradebookLinkRequest {
  if (!current && state.assessmentId) return { assessmentId: state.assessmentId };
  const maxScore = parseDecimal(state.maxScore);
  const weight = parseDecimal(state.weight);
  return {
    ...(!current && state.subjectId ? { subjectId: state.subjectId } : {}),
    ...(state.academicPeriodId && state.academicPeriodId !== (current?.academicPeriodId ?? "") ? { academicPeriodId: state.academicPeriodId } : {}),
    ...(maxScore !== null && maxScore !== current?.maxScore ? { maxScore } : {}),
    ...(weight !== null && weight !== current?.weight ? { weight } : {}),
  };
}

/** The assessments worth offering to take the marks (the API checks again, and refuses one whose marks differ). */
export function linkCandidates(assessments: readonly Assessment[], subjectId: string | undefined): Assessment[] {
  return assessments.filter(
    (a) => a.status !== "PUBLISHED" && a.assessmentType !== "QUIZ" && !a.assignmentId && !a.rubricId && (!subjectId || a.subjectId === subjectId),
  );
}

/** The students of the gradebook who are addressed by the assignment. */
export function addressedStudents(students: readonly GradebookStudent[], assignment: Pick<Assignment, "assignedToAll" | "targetStudentIds">): GradebookStudent[] {
  if (assignment.assignedToAll) return [...students];
  const addressed = new Set(assignment.targetStudentIds ?? []);
  return students.filter((s) => addressed.has(s.studentId));
}

/** The entries of one save: only the changed cells, each with the version the teacher saw; unreadable text is named, not sent. */
export function scoreEntries(drafts: Readonly<Record<string, string>>, results: readonly GradingResult[]): { entries: ResultEntry[]; invalid: string[] } {
  const stored = new Map(results.map((r) => [r.studentId, r]));
  const entries: ResultEntry[] = [];
  const invalid: string[] = [];
  for (const [studentId, text] of Object.entries(drafts)) {
    const draft: Draft = { text };
    const base = stored.get(studentId);
    if (!isDirty(draft, base)) continue;
    const built = buildEntry(studentId, draft, base);
    if (!built) continue;
    if (built.ok) entries.push(built.entry);
    else invalid.push(studentId);
  }
  return { entries, invalid };
}

export const scoreText = (result: GradingResult | undefined): string => cellText(result);

export interface GroupMarkState {
  score: string;
  /** A member's own score; empty = the group's. */
  adjustments: Record<string, string>;
}

export function groupMarkForm(group: Pick<AssignmentGroup, "mark">): GroupMarkState {
  return {
    score: group.mark ? String(group.mark.score) : "",
    adjustments: Object.fromEntries((group.mark?.adjustments ?? []).map((a) => [a.studentId, String(a.score)])),
  };
}

/** The body of a group's mark, or null when a number cannot be read. */
export function groupMarkBody(state: GroupMarkState, members: readonly { studentId: string }[]): GroupMarkRequest | null {
  const score = parseDecimal(state.score);
  if (score === null) return null;
  const adjustments: NonNullable<GroupMarkRequest["adjustments"]> = [];
  for (const { studentId } of members) {
    const text = (state.adjustments[studentId] ?? "").trim();
    if (!text) continue;
    const own = parseDecimal(text);
    if (own === null) return null;
    adjustments.push({ studentId, score: own });
  }
  return { score, adjustments };
}
