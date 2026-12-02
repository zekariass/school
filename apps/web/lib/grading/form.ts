import { MAX_TITLE } from "./view";
import type { Assessment, AssessmentCreate, AssessmentType, AssessmentUpdate } from "./types";

/** The assessment form: what is typed, what is checked before sending (shape only; the API decides the rest) and what is sent. */

export interface AssessmentFormState {
  title: string;
  assessmentType: AssessmentType;
  subjectId: string;
  academicPeriodId: string;
  /** `YYYY-MM-DD`, the school's day. */
  assessedOn: string;
  maxScore: string;
  weight: string;
  gradingSchemeId: string;
  rubricId: string;
}

export type FormProblem = "titleRequired" | "titleTooLong" | "maxRequired" | "maxInvalid" | "weightInvalid" | "dateInvalid";

export const initialForm = (): AssessmentFormState => ({
  title: "",
  assessmentType: "EXAM",
  subjectId: "",
  academicPeriodId: "",
  assessedOn: "",
  maxScore: "",
  weight: "",
  gradingSchemeId: "",
  rubricId: "",
});

export const formFromAssessment = (a: Assessment): AssessmentFormState => ({
  title: a.title,
  assessmentType: a.assessmentType,
  subjectId: a.subjectId ?? "",
  academicPeriodId: a.academicPeriodId ?? "",
  assessedOn: a.assessedOn ?? "",
  maxScore: a.maxScore === undefined ? "" : String(a.maxScore),
  weight: a.weight === undefined ? "" : String(a.weight),
  gradingSchemeId: a.gradingSchemeId ?? "",
  rubricId: a.rubricId ?? "",
});

/** A decimal typed with a point or a comma; null when it is not one or has more than two decimals. */
export function parseDecimal(text: string): number | null {
  const value = text.trim();
  if (!/^\d+([.,]\d{1,2})?$|^[.,]\d{1,2}$/.test(value)) return null;
  const number = Number(value.replace(",", "."));
  return Number.isFinite(number) ? number : null;
}

/** With a rubric the maximum is the rubric's own (the API fills it in), so the field may stay empty. */
export function formProblems(state: AssessmentFormState): FormProblem[] {
  const out: FormProblem[] = [];
  const title = state.title.trim();
  if (!title) out.push("titleRequired");
  else if (title.length > MAX_TITLE) out.push("titleTooLong");
  if (state.rubricId === "") {
    if (state.maxScore.trim() === "") out.push("maxRequired");
    else if (!(parseDecimal(state.maxScore) ?? 0)) out.push("maxInvalid");
  } else if (state.maxScore.trim() !== "" && parseDecimal(state.maxScore) === null) out.push("maxInvalid");
  if (state.weight.trim() !== "" && parseDecimal(state.weight) === null) out.push("weightInvalid");
  if (state.assessedOn !== "" && !/^\d{4}-\d{2}-\d{2}$/.test(state.assessedOn)) out.push("dateInvalid");
  return out;
}

export function buildCreateBody(state: AssessmentFormState): AssessmentCreate {
  const maxScore = state.maxScore.trim() === "" ? undefined : parseDecimal(state.maxScore);
  const weight = state.weight.trim() === "" ? undefined : parseDecimal(state.weight);
  return {
    title: state.title.trim(),
    assessmentType: state.assessmentType,
    ...(state.subjectId ? { subjectId: state.subjectId } : {}),
    ...(state.academicPeriodId ? { academicPeriodId: state.academicPeriodId } : {}),
    ...(state.assessedOn ? { assessedOn: state.assessedOn } : {}),
    ...(state.rubricId ? { rubricId: state.rubricId } : {}),
    ...(state.gradingSchemeId ? { gradingSchemeId: state.gradingSchemeId } : {}),
    ...(maxScore !== undefined && maxScore !== null && !state.rubricId ? { maxScore } : {}),
    ...(weight !== undefined && weight !== null ? { weight } : {}),
  };
}

/** Only what changed is sent (the API keeps absent fields); the maximum, scheme and rubric are left out once a mark is entered. */
export function buildUpdateBody(state: AssessmentFormState, current: Assessment): AssessmentUpdate {
  const body: AssessmentUpdate = {};
  const title = state.title.trim();
  if (title !== current.title) body.title = title;
  if (state.academicPeriodId && state.academicPeriodId !== (current.academicPeriodId ?? "")) body.academicPeriodId = state.academicPeriodId;
  if (state.assessedOn && state.assessedOn !== (current.assessedOn ?? "")) body.assessedOn = state.assessedOn;
  const weight = state.weight.trim() === "" ? undefined : parseDecimal(state.weight);
  if (weight !== undefined && weight !== null && weight !== current.weight) body.weight = weight;
  const marked = current.counts.marked + current.counts.absent + current.counts.excused > 0;
  if (!marked) {
    const maxScore = state.maxScore.trim() === "" ? undefined : parseDecimal(state.maxScore);
    if (!state.rubricId && maxScore !== undefined && maxScore !== null && maxScore !== current.maxScore) body.maxScore = maxScore;
    if (state.gradingSchemeId && state.gradingSchemeId !== (current.gradingSchemeId ?? "")) body.gradingSchemeId = state.gradingSchemeId;
    if (state.rubricId && state.rubricId !== (current.rubricId ?? "")) body.rubricId = state.rubricId;
  }
  return body;
}

export const hasChanges = (body: AssessmentUpdate): boolean => Object.keys(body).length > 0;

/** The same body means the same retry: a key is kept for it (and renewed after a success). */
export function submissionFingerprint(body: AssessmentCreate): string {
  return JSON.stringify(body);
}
