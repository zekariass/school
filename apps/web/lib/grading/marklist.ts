import { parseDecimal } from "./form";
import type {
  AmendmentReason,
  AmendmentRequest,
  AmendmentTarget,
  GradebookStudent,
  MarklistRow,
  PeriodResult,
  PeriodResultUpdate,
  PromotionDecision,
  ReopenReason,
} from "./types";

/**
 * Pure helpers of the marklist, amendment and class result screens. Nothing here works out, filters or orders a mark or a
 * rank: the scores, labels, ranks and the order of the students are the API's, and so is who may do what.
 */

export const REOPEN_REASONS: readonly ReopenReason[] = ["CORRECTION", "INCOMPLETE", "ENTERED_IN_ERROR", "OTHER"];
export const AMENDMENT_REASONS: readonly AmendmentReason[] = ["MARKING_ERROR", "RECHECK", "ENTRY_ERROR", "APPEAL", "OTHER"];
export const PROMOTION_DECISIONS: readonly PromotionDecision[] = ["NONE", "PROMOTED", "REPEAT", "CONDITIONAL"];
export const MAX_NOTE = 300;
export const MAX_CONDUCT = 40;
export const MAX_HOMEROOM = 1000;

/** One line per student of the sheet, in the API's order, with the API's row for them. */
export function sheetLines(students: readonly GradebookStudent[], rows: readonly MarklistRow[]): { student: GradebookStudent; row: MarklistRow | undefined }[] {
  const byStudent = new Map(rows.map((r) => [r.studentId, r] as const));
  return students.map((student) => ({ student, row: byStudent.get(student.studentId) }));
}

// --- amendments --------------------------------------------------------------------------------

export interface AmendmentFormState {
  studentId: string;
  target: AmendmentTarget;
  assessmentId: string;
  newScore: string;
  reasonCode: AmendmentReason;
  note: string;
}

export const initialAmendment = (): AmendmentFormState => ({ studentId: "", target: "RESULT", assessmentId: "", newScore: "", reasonCode: "MARKING_ERROR", note: "" });

export type AmendmentProblem = "student" | "assessment" | "score" | "note";

export function amendmentProblems(state: AmendmentFormState): AmendmentProblem[] {
  const out: AmendmentProblem[] = [];
  if (!state.studentId) out.push("student");
  if (state.target === "RESULT" && !state.assessmentId) out.push("assessment");
  if (parseDecimal(state.newScore) === null) out.push("score");
  if (state.note.trim().length > MAX_NOTE) out.push("note");
  return out;
}

/** A change of a mark names its assessment; a change of the period score names none. */
export const amendmentBody = (state: AmendmentFormState): AmendmentRequest => ({
  studentId: state.studentId,
  target: state.target,
  ...(state.target === "RESULT" ? { assessmentId: state.assessmentId } : {}),
  newScore: parseDecimal(state.newScore) ?? 0,
  reasonCode: state.reasonCode,
  ...(state.note.trim() ? { note: state.note.trim() } : {}),
});

// --- the homeroom's words on a period result ---------------------------------------------------

export interface HomeroomFormState {
  conductLabel: string;
  homeroomComment: string;
  promotionDecision: PromotionDecision;
}

export const homeroomFrom = (r: PeriodResult): HomeroomFormState => ({
  conductLabel: r.conductLabel ?? "",
  homeroomComment: r.homeroomComment ?? "",
  promotionDecision: r.promotionDecision,
});

/** Empty text clears; the promotion decision is sent only in the last period of the year (`yearEnd`, from the API). */
export const homeroomBody = (state: HomeroomFormState, result: Pick<PeriodResult, "version">, yearEnd: boolean): PeriodResultUpdate => ({
  conductLabel: state.conductLabel.trim(),
  homeroomComment: state.homeroomComment.trim(),
  ...(yearEnd ? { promotionDecision: state.promotionDecision } : {}),
  expectedVersion: result.version,
});
