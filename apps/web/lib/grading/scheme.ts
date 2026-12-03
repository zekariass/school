import { parseDecimal } from "./form";
import type { BandRequest, Rubric, RubricRequest, Scheme, SchemeRequest, SchemeType } from "./types";

export type RoundingMode = NonNullable<Scheme["roundingMode"]>;

/** Forms of the grading schemes and rubrics (school administrators). Shape checks only: overlaps, gaps and limits are the API's. */

export const SCHEME_TYPES: readonly SchemeType[] = ["PERCENTAGE", "NUMERIC", "LETTER", "GPA", "PASS_FAIL", "CUSTOM"];
export const MAX_NAME = 120;
export const MAX_BANDS = 30;
export const MAX_CRITERIA = 20;
export const MIN_LEVELS = 2;
export const MAX_LEVELS = 10;

// --- schemes -----------------------------------------------------------------------------------

export interface BandForm {
  label: string;
  minValue: string;
  maxValue: string;
  gpaValue: string;
}

export interface SchemeFormState {
  name: string;
  schemeType: SchemeType;
  maxValue: string;
  bands: BandForm[];
  makeDefault: boolean;
  /** The rounding of a computed period score: how many decimals it keeps and how it is rounded. */
  roundingPlaces: string;
  roundingMode: RoundingMode;
}

export type SchemeProblem = "nameRequired" | "nameTooLong" | "maxInvalid" | "tooManyBands" | "bandLabel" | "bandRange" | "bandGpa";

export const ROUNDING_MODES: readonly RoundingMode[] = ["HALF_UP", "HALF_EVEN", "CEILING", "FLOOR"];
export const ROUNDING_PLACES: readonly string[] = ["0", "1", "2"];

export const emptyBand = (): BandForm => ({ label: "", minValue: "", maxValue: "", gpaValue: "" });

export const initialScheme = (): SchemeFormState => ({
  name: "",
  schemeType: "PERCENTAGE",
  maxValue: "100",
  bands: [emptyBand()],
  makeDefault: false,
  roundingPlaces: "2",
  roundingMode: "HALF_UP",
});

const text = (n: number | undefined): string => (n === undefined ? "" : String(n));

export const schemeFormFrom = (scheme: Scheme): SchemeFormState => ({
  name: scheme.name,
  schemeType: scheme.schemeType,
  maxValue: text(scheme.maxValue),
  // The API sends the highest band first; the form lists them lowest first, the way a teacher thinks of a scale.
  bands: [...scheme.bands].reverse().map((b) => ({ label: b.label, minValue: text(b.minValue), maxValue: text(b.maxValue), gpaValue: text(b.gpaValue) })),
  makeDefault: scheme.defaultScheme,
  roundingPlaces: String(scheme.roundingPlaces ?? 2),
  roundingMode: scheme.roundingMode ?? "HALF_UP",
});

export function schemeProblems(state: SchemeFormState): SchemeProblem[] {
  const out: SchemeProblem[] = [];
  const name = state.name.trim();
  if (!name) out.push("nameRequired");
  else if (name.length > MAX_NAME) out.push("nameTooLong");
  const scale = parseDecimal(state.maxValue);
  if (!scale) out.push("maxInvalid");
  if (state.bands.length > MAX_BANDS) out.push("tooManyBands");
  if (state.bands.some((b) => b.label.trim() === "")) out.push("bandLabel");
  if (
    state.bands.some((b) => {
      const min = parseDecimal(b.minValue);
      const max = parseDecimal(b.maxValue);
      return min === null || max === null || min > max || (!!scale && max > scale);
    })
  )
    out.push("bandRange");
  if (state.bands.some((b) => b.gpaValue.trim() !== "" && parseDecimal(b.gpaValue) === null)) out.push("bandGpa");
  return out;
}

export function schemeBody(state: SchemeFormState): SchemeRequest {
  const bands: BandRequest[] = state.bands.map((b) => ({
    label: b.label.trim(),
    minValue: parseDecimal(b.minValue) ?? 0,
    maxValue: parseDecimal(b.maxValue) ?? 0,
    ...(b.gpaValue.trim() !== "" ? { gpaValue: parseDecimal(b.gpaValue) ?? 0 } : {}),
  }));
  return {
    name: state.name.trim(),
    schemeType: state.schemeType,
    maxValue: parseDecimal(state.maxValue) ?? 100,
    bands,
    makeDefault: state.makeDefault,
    roundingPlaces: Number(state.roundingPlaces),
    roundingMode: state.roundingMode,
  };
}

/** The scheme the API says is in force for the school, then the country's: only the default's name is shown ("In use"). */
export const defaultOf = (schemes: readonly Scheme[]): Scheme | undefined => schemes.find((s) => s.defaultScheme);

/** The school's own schemes and the country's templates, each in the API's order. */
export function splitSchemes(schemes: readonly Scheme[]): { own: Scheme[]; templates: Scheme[] } {
  return { own: schemes.filter((s) => !s.template), templates: schemes.filter((s) => s.template) };
}

// --- rubrics -----------------------------------------------------------------------------------

export interface LevelForm {
  label: string;
  points: string;
  description: string;
}

export interface CriterionForm {
  title: string;
  description: string;
  weight: string;
  levels: LevelForm[];
}

export interface RubricFormState {
  title: string;
  description: string;
  visibility: "PRIVATE" | "SCHOOL";
  criteria: CriterionForm[];
}

export type RubricProblem = "titleRequired" | "titleTooLong" | "noCriteria" | "tooManyCriteria" | "criterionTitle" | "levelCount" | "levelLabel" | "levelPoints" | "weightInvalid";

export const emptyLevel = (): LevelForm => ({ label: "", points: "", description: "" });
export const emptyCriterion = (): CriterionForm => ({ title: "", description: "", weight: "1", levels: [emptyLevel(), emptyLevel()] });
export const initialRubric = (): RubricFormState => ({ title: "", description: "", visibility: "PRIVATE", criteria: [emptyCriterion()] });

export const rubricFormFrom = (rubric: Rubric): RubricFormState => ({
  title: rubric.title,
  description: rubric.description ?? "",
  visibility: rubric.visibility,
  criteria: rubric.criteria.map((c) => ({
    title: c.title,
    description: c.description ?? "",
    weight: text(c.weight),
    levels: c.levels.map((l) => ({ label: l.label, points: text(l.points), description: l.description ?? "" })),
  })),
});

export function rubricProblems(state: RubricFormState): RubricProblem[] {
  const out = new Set<RubricProblem>();
  const title = state.title.trim();
  if (!title) out.add("titleRequired");
  else if (title.length > MAX_NAME) out.add("titleTooLong");
  if (state.criteria.length === 0) out.add("noCriteria");
  if (state.criteria.length > MAX_CRITERIA) out.add("tooManyCriteria");
  for (const c of state.criteria) {
    if (c.title.trim() === "") out.add("criterionTitle");
    if (c.weight.trim() !== "" && !parseDecimal(c.weight)) out.add("weightInvalid");
    if (c.levels.length < MIN_LEVELS || c.levels.length > MAX_LEVELS) out.add("levelCount");
    for (const l of c.levels) {
      if (l.label.trim() === "") out.add("levelLabel");
      if (parseDecimal(l.points) === null) out.add("levelPoints");
    }
  }
  return [...out];
}

export function rubricBody(state: RubricFormState): RubricRequest {
  return {
    title: state.title.trim(),
    ...(state.description.trim() ? { description: state.description.trim() } : {}),
    visibility: state.visibility,
    criteria: state.criteria.map((c) => ({
      title: c.title.trim(),
      ...(c.description.trim() ? { description: c.description.trim() } : {}),
      weight: c.weight.trim() === "" ? 1 : (parseDecimal(c.weight) ?? 1),
      levels: c.levels.map((l) => ({ label: l.label.trim(), points: parseDecimal(l.points) ?? 0, ...(l.description.trim() ? { description: l.description.trim() } : {}) })),
    })),
  };
}

/** The most points a rubric can give: each criterion's best level times its weight (a preview; the API computes it). */
export function rubricMaxPoints(state: RubricFormState): number {
  let total = 0;
  for (const c of state.criteria) {
    const weight = c.weight.trim() === "" ? 1 : (parseDecimal(c.weight) ?? 0);
    const best = Math.max(0, ...c.levels.map((l) => parseDecimal(l.points) ?? 0));
    total += best * weight;
  }
  return Math.round(total * 100) / 100;
}

export const moveItem = <T,>(items: readonly T[], from: number, to: number): T[] => {
  if (to < 0 || to >= items.length || from === to) return [...items];
  const copy = [...items];
  const [item] = copy.splice(from, 1);
  copy.splice(to, 0, item!);
  return copy;
};
