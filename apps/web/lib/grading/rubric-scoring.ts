import type { Rubric } from "./types";

/** The level chosen for one criterion in the picker, with an optional comment. */
export interface RubricChoice {
  levelId: string;
  comment: string;
}

/**
 * A preview of the mark a choice of levels gives: each criterion's level points times the criterion's weight, summed. The API
 * computes the real mark when it saves (the grid never sends this number for a rubric assessment); this is only what the
 * picker shows while the teacher chooses.
 */
export function rubricPreview(rubric: Pick<Rubric, "criteria">, choices: Readonly<Record<string, RubricChoice>>): number {
  let total = 0;
  for (const criterion of rubric.criteria) {
    const levelId = choices[criterion.id]?.levelId;
    const level = criterion.levels.find((l) => l.id === levelId);
    if (level) total += level.points * criterion.weight;
  }
  return Math.round(total * 100) / 100;
}

/** True when every criterion has a level (the API refuses a rubric mark with a criterion left out). */
export function rubricComplete(rubric: Pick<Rubric, "criteria">, choices: Readonly<Record<string, RubricChoice>>): boolean {
  return rubric.criteria.every((c) => c.levels.some((l) => l.id === choices[c.id]?.levelId));
}
