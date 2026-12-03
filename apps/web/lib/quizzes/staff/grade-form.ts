import { numberText, parseDecimal } from "../number";
import type { AttemptAnswer, GradeEntry } from "./types";

/** The points and words a teacher gives, in component state. Pure: no score is added up here. */
export interface GradeDraft {
  points: string;
  feedback: string;
}

export const MAX_FEEDBACK = 2000;

export function gradeDraftsFrom(answers: readonly AttemptAnswer[]): Record<string, GradeDraft> {
  return Object.fromEntries(answers.map((a) => [a.questionId, { points: numberText(a.pointsAwarded), feedback: a.feedback ?? "" }]));
}

export type GradeProblem = "pointsInvalid" | "pointsMissing";

/**
 * The entries of what changed, and what is wrong with them by question. An entry always carries points; feedback only when it
 * changed (an empty one clears it).
 */
export function gradeEntries(
  answers: readonly AttemptAnswer[],
  drafts: Readonly<Record<string, GradeDraft>>,
): { entries: GradeEntry[]; problems: Record<string, GradeProblem> } {
  const entries: GradeEntry[] = [];
  const problems: Record<string, GradeProblem> = {};
  for (const a of answers) {
    const draft = drafts[a.questionId];
    if (!draft) continue;
    const feedbackChanged = draft.feedback.trim() !== (a.feedback ?? "").trim();
    const pointsChanged = draft.points.trim() !== numberText(a.pointsAwarded);
    if (!feedbackChanged && !pointsChanged) continue;
    if (!draft.points.trim()) {
      problems[a.questionId] = "pointsMissing";
      continue;
    }
    const points = parseDecimal(draft.points, 2);
    if (points === null || points < 0 || points > a.points) {
      problems[a.questionId] = "pointsInvalid";
      continue;
    }
    entries.push({ questionId: a.questionId, pointsAwarded: points, ...(feedbackChanged ? { feedback: draft.feedback.trim() } : {}) });
  }
  return { entries, problems };
}
