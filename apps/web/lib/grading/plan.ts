import { parseDecimal } from "./form";
import type { Assessment, ComponentType, GradebookAssessment, Plan, PlanChangeReason, PlanComponentRequest, PlanRequest, PlanUpdateRequest } from "./types";

/**
 * The assessment plan form of a subject in a period. Shape checks only: whether the weights add up, whether a component is in
 * use and whether the plan may change at all are the API's to decide (its refusal is shown as its own sentence).
 */

export const COMPONENT_TYPES: readonly ComponentType[] = ["QUIZ", "TEST", "ASSIGNMENT", "MIDTERM", "FINAL", "PROJECT", "PARTICIPATION", "CUSTOM"];
export const PLAN_REASONS: readonly PlanChangeReason[] = ["CORRECTION", "SCHOOL_POLICY", "ENTERED_IN_ERROR", "OTHER"];
export const MAX_COMPONENTS = 12;
export const MAX_COMPONENT_NAME = 80;
export const MAX_DROP = 10;

export interface ComponentForm {
  /** Present for a component the plan already has (it keeps its assessments). */
  id?: string;
  name: string;
  componentType: ComponentType;
  weightPct: string;
  maxScore: string;
  dropLowestN: string;
}

export interface PlanFormState {
  gradingSchemeId: string;
  components: ComponentForm[];
  reasonCode: PlanChangeReason | "";
}

export const emptyComponent = (): ComponentForm => ({ name: "", componentType: "TEST", weightPct: "", maxScore: "", dropLowestN: "0" });

export const initialPlanForm = (): PlanFormState => ({ gradingSchemeId: "", components: [emptyComponent()], reasonCode: "" });

export const planFormFrom = (plan: Plan): PlanFormState => ({
  gradingSchemeId: plan.gradingSchemeId ?? "",
  components: plan.components.map((c) => ({
    id: c.id,
    name: c.name,
    componentType: c.componentType,
    weightPct: String(c.weightPct),
    maxScore: String(c.maxScore),
    dropLowestN: String(c.dropLowestN),
  })),
  reasonCode: "",
});

export type PlanProblem = "noComponents" | "tooMany" | "name" | "weight" | "max" | "drop" | "reason";

export function planProblems(state: PlanFormState, options: { reasonRequired?: boolean } = {}): PlanProblem[] {
  const out = new Set<PlanProblem>();
  if (state.components.length === 0) out.add("noComponents");
  if (state.components.length > MAX_COMPONENTS) out.add("tooMany");
  for (const c of state.components) {
    const name = c.name.trim();
    if (!name || name.length > MAX_COMPONENT_NAME) out.add("name");
    const weight = parseDecimal(c.weightPct);
    if (weight === null || weight <= 0 || weight > 100) out.add("weight");
    const max = parseDecimal(c.maxScore);
    if (max === null || max <= 0 || max > 99_999.99) out.add("max");
    const drop = c.dropLowestN.trim() === "" ? "0" : c.dropLowestN.trim();
    if (!/^\d+$/.test(drop) || Number(drop) > MAX_DROP) out.add("drop");
  }
  if (options.reasonRequired && !state.reasonCode) out.add("reason");
  return [...out];
}

export const planComponents = (state: PlanFormState): PlanComponentRequest[] =>
  state.components.map((c) => ({
    ...(c.id ? { id: c.id } : {}),
    name: c.name.trim(),
    componentType: c.componentType,
    weightPct: parseDecimal(c.weightPct) ?? 0,
    maxScore: parseDecimal(c.maxScore) ?? 0,
    dropLowestN: Number(c.dropLowestN.trim() || "0"),
  }));

export const planCreateBody = (subjectId: string, academicPeriodId: string, state: PlanFormState): PlanRequest => ({
  subjectId,
  academicPeriodId,
  ...(state.gradingSchemeId ? { gradingSchemeId: state.gradingSchemeId } : {}),
  components: planComponents(state),
});

/** The whole plan is replaced; the version the editor saw travels with it, so a plan changed since is refused. */
export const planUpdateBody = (state: PlanFormState, plan: Pick<Plan, "version">): PlanUpdateRequest => ({
  ...(state.gradingSchemeId ? { gradingSchemeId: state.gradingSchemeId } : {}),
  components: planComponents(state),
  ...(state.reasonCode ? { reasonCode: state.reasonCode } : {}),
  expectedVersion: plan.version,
});

/** What the weights typed so far add up to: a help while filling the form in (the API's `weightTotal` is what counts). */
export const weightPreview = (state: PlanFormState): number =>
  Math.round(state.components.reduce((sum, c) => sum + (parseDecimal(c.weightPct) ?? 0), 0) * 100) / 100;

/** The plan that computes the group's period grades: ACTIVE or LOCKED (a draft counts for nothing). */
export const countingPlan = (plans: readonly Plan[] | undefined): Plan | undefined => plans?.find((p) => p.status !== "DRAFT");

export interface PlanAssessment {
  assessment: GradebookAssessment;
  /** The component of this plan the assessment is in, if any. */
  componentId: string | undefined;
}

/**
 * The assessments the plan's screen lists: the gradebook's columns for the same subject and period (the API narrows them),
 * each with the component the class's assessment list says it is in.
 */
export function planAssessments(plan: Pick<Plan, "components">, columns: readonly GradebookAssessment[], all: readonly Assessment[]): PlanAssessment[] {
  const ids = new Set(plan.components.map((c) => c.id));
  const componentOf = new Map(all.map((a) => [a.id, a.assessmentPlanComponentId] as const));
  return columns.map((assessment) => {
    const componentId = componentOf.get(assessment.id);
    return { assessment, componentId: componentId && ids.has(componentId) ? componentId : undefined };
  });
}
