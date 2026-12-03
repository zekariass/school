import type { RubricChoice } from "@/lib/grading/rubric-scoring";
import type { Rubric } from "@/lib/grading/types";
import type { PortfolioFeedback, PortfolioFeedbackBody } from "./queries";

/** The limits the API enforces (the API still decides). */
export const MAX_FEEDBACK = 2000;
export const MAX_CRITERION_COMMENT = 300;

/** The rubric of an older feedback that no longer exists: the teacher must choose again before saving. */
export const GONE_RUBRIC = "__gone__";

export interface FeedbackFormState {
  body: string;
  /** Empty for no rubric. */
  rubricId: string;
  choices: Record<string, RubricChoice>;
}

export function feedbackForm(existing?: PortfolioFeedback): FeedbackFormState {
  if (!existing) return { body: "", rubricId: "", choices: {} };
  return {
    body: existing.body ?? "",
    rubricId: existing.rubricId ?? (existing.scores.length > 0 ? GONE_RUBRIC : ""),
    choices: Object.fromEntries(existing.scores.map((s) => [s.criterionId, { levelId: s.levelId, comment: s.comment ?? "" }])),
  };
}

export type FeedbackProblem = "required" | "tooLong" | "rubricUnavailable" | "rubricIncomplete" | "commentTooLong";

/** `rubric` is the chosen rubric as the API lists it today (undefined when none is chosen or it is not available). */
export function feedbackProblem(state: FeedbackFormState, rubric: Rubric | undefined): FeedbackProblem | null {
  const body = state.body.trim();
  if (body.length > MAX_FEEDBACK) return "tooLong";
  if (!state.rubricId) return body ? null : "required";
  if (!rubric || rubric.id !== state.rubricId) return "rubricUnavailable";
  for (const criterion of rubric.criteria) {
    const choice = state.choices[criterion.id];
    if (!choice || !criterion.levels.some((l) => l.id === choice.levelId)) return "rubricIncomplete";
    if (choice.comment.trim().length > MAX_CRITERION_COMMENT) return "commentTooLong";
  }
  return null;
}

/** The whole feedback (create and edit both replace it): the text, and one level per criterion of the rubric. */
export function buildFeedbackBody(state: FeedbackFormState, rubric: Rubric | undefined): PortfolioFeedbackBody {
  const body = state.body.trim() || undefined;
  if (!state.rubricId || !rubric) return { body };
  return {
    body,
    rubricId: rubric.id,
    scores: rubric.criteria.map((criterion) => ({
      criterionId: criterion.id,
      levelId: state.choices[criterion.id]!.levelId,
      comment: state.choices[criterion.id]!.comment.trim() || undefined,
    })),
  };
}
