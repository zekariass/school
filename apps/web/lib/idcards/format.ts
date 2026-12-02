import type { components } from "@school/api-client";

/**
 * Student numbers (M35 web), pure parts: the format form, its request, and the bulk-numbering plan. A student number is an
 * identifier, never a credential: it is shown on the staff screens and on the card, never in a URL, and no endpoint takes it.
 */

type S = components["schemas"];

export type NumberFormat = S["StudentNumberFormatView"];
export type NumberFormatBody = S["CreateStudentNumberFormat"];
export type NumberFormatPreview = S["StudentNumberFormatPreview"];
export type Generation = S["StudentNumberGenerationResult"];

export const SEQ_WIDTH = { min: 3, max: 9, default: 5 } as const;
export const PREFIX_MAX = 12;
export const RESET_POLICIES = ["NEVER", "YEARLY"] as const;
export type ResetPolicy = (typeof RESET_POLICIES)[number];

/** What the person types: strings for the text fields, so a half-typed value is never lost. */
export interface FormatForm {
  prefix: string;
  includeYear: boolean;
  seqWidth: string;
  checkDigit: boolean;
  resetPolicy: ResetPolicy;
  /** "" is the whole school. */
  campusId: string;
}

export const EMPTY_FORMAT_FORM: FormatForm = { prefix: "", includeYear: true, seqWidth: String(SEQ_WIDTH.default), checkDigit: true, resetPolicy: "NEVER", campusId: "" };

export interface FormatErrors {
  prefix?: "invalid";
  seqWidth?: "range";
  resetPolicy?: "needsYear";
}

export type FormatParse = { ok: true; body: NumberFormatBody } | { ok: false; errors: FormatErrors };

const PREFIX = /^[A-Za-z0-9]*$/;
const WHOLE = /^\d{1,2}$/;

/** The form as the API's request: the prefix upper-cased (the API does the same), a yearly reset only with the year in the number. */
export function parseFormatForm(form: FormatForm): FormatParse {
  const errors: FormatErrors = {};
  const prefix = form.prefix.trim();
  if (prefix.length > PREFIX_MAX || !PREFIX.test(prefix)) errors.prefix = "invalid";
  const typed = form.seqWidth.trim();
  const width = typed === "" ? SEQ_WIDTH.default : WHOLE.test(typed) ? Number(typed) : Number.NaN;
  if (!(width >= SEQ_WIDTH.min && width <= SEQ_WIDTH.max)) errors.seqWidth = "range";
  if (form.resetPolicy === "YEARLY" && !form.includeYear) errors.resetPolicy = "needsYear";
  if (Object.keys(errors).length > 0) return { ok: false, errors };
  return {
    ok: true,
    body: {
      prefix: prefix.toUpperCase(),
      includeYear: form.includeYear,
      seqWidth: width,
      checkDigit: form.checkDigit,
      resetPolicy: form.resetPolicy,
      ...(form.campusId ? { campusId: form.campusId } : {}),
    },
  };
}

/** The form for an existing format (to start a new one from it). */
export function formFromFormat(format: NumberFormat): FormatForm {
  return {
    prefix: format.prefix,
    includeYear: format.includeYear,
    seqWidth: String(format.seqWidth),
    checkDigit: format.checkDigit,
    resetPolicy: format.resetPolicy === "YEARLY" ? "YEARLY" : "NEVER",
    campusId: format.campusId ?? "",
  };
}

/** The active formats first (the whole school's, then each campus's), then the history newest first (the API's order). */
export function splitFormats(formats: readonly NumberFormat[]): { active: NumberFormat[]; history: NumberFormat[] } {
  const active = formats.filter((f) => f.active).sort((a, b) => Number(!!a.campusId) - Number(!!b.campusId));
  return { active, history: formats.filter((f) => !f.active) };
}

/** A new format replaces the active one of its scope: the screen says so before it is saved. */
export function replacesActive(formats: readonly NumberFormat[], campusId: string): NumberFormat | undefined {
  return formats.find((f) => f.active && (f.campusId ?? "") === campusId);
}

/** The request of the dry run (the API's default) and of the confirmed run, which carries the count the dry run showed. */
export const dryRunRequest = (): S["StudentNumberGenerationRequest"] => ({ dryRun: true });
export const confirmedRunRequest = (shown: Pick<Generation, "total">): S["StudentNumberGenerationRequest"] => ({ dryRun: false, expectedCount: shown.total });

/** What the dry run says in one place: how many, the first and the last number, and what a single call will do. */
export interface GenerationSummary {
  total: number;
  batch: number;
  first: string | null;
  last: string | null;
  withoutFormat: number;
  /** More than one call is needed (a call numbers at most 5,000). */
  needsMoreCalls: boolean;
  /** There is something to run. */
  canRun: boolean;
}

export function summarizeGeneration(result: Generation): GenerationSummary {
  return {
    total: result.total,
    batch: result.batch,
    first: result.first ?? null,
    last: result.last ?? null,
    withoutFormat: result.withoutFormat,
    needsMoreCalls: result.total > result.batch,
    canRun: result.batch > 0,
  };
}

/** The 409 that says the dry run is out of date (the count moved): the screen asks for a new dry run. */
export const GENERATION_CHANGED = "student_number.generation_changed";

/** The year a preview is for: the school-local year of the given date (`YYYY-MM-DD`). */
export const yearOf = (isoDate: string): number => Number(isoDate.slice(0, 4));
