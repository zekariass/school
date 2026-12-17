/**
 * The school's own lesson-plan formats and reviewer appointments (`school.lesson_plans.manage`). A format is data: an ordered list
 * of sections with a type, whether a submission needs it, a length limit and a heading per language. A template never changes
 * once made, so "edit" is a new version under the same code (the API retires the earlier ones). Pure; the API decides again on
 * every call and its sentences are shown as they are.
 */
import type { LessonPlanReviewer, Level, SchoolTemplateRequest, Template, TemplateField } from "./types";

export const TEMPLATE_LIMITS = {
  codeMin: 2,
  codeMax: 64,
  fieldsMax: 30,
  label: 200,
  maxLengthMin: 1,
  maxLengthMax: 10_000,
} as const;

export const CODE_PATTERN = /^[A-Z][A-Z0-9_]{1,63}$/;

/** The API's defaults for a section's length when none is given (one activity for ACTIVITIES). */
export const DEFAULT_MAX_LENGTH: Record<TemplateField["type"], number> = { TEXT: 300, LONG_TEXT: 4000, ACTIVITIES: 500 };

export const FIELD_TYPES = ["TEXT", "LONG_TEXT", "ACTIVITIES"] as const satisfies readonly TemplateField["type"][];

export interface FieldDraft {
  /** For the list on screen only. */
  id: number;
  /** Kept from the template this version is made from; a new section gets a generated one. Never typed. */
  key: string;
  type: TemplateField["type"];
  required: boolean;
  /** As typed. */
  maxLength: string;
  labels: Record<string, string>;
}

export interface TemplateDraft {
  code: string;
  /** A new version keeps its code and level. */
  locked: boolean;
  planLevel: Level;
  names: Record<string, string>;
  fields: FieldDraft[];
}

let fieldId = 0;

export function newFieldDraft(used: readonly string[], type: TemplateField["type"] = "TEXT"): FieldDraft {
  return { id: ++fieldId, key: nextKey(used), type, required: false, maxLength: String(DEFAULT_MAX_LENGTH[type]), labels: {} };
}

/** `section_1`, `section_2`, ...: a key the person never types (labels are what they see; Amharic cannot make a key). */
export function nextKey(used: readonly string[]): string {
  let n = used.length + 1;
  while (used.includes(`section_${n}`)) n += 1;
  return `section_${n}`;
}

export function emptyTemplateDraft(): TemplateDraft {
  return { code: "", locked: false, planLevel: "DAILY", names: {}, fields: [newFieldDraft([])] };
}

/**
 * A draft from an existing template. `version` keeps the code and level (the next version of the school's own format);
 * `copy` starts a new format of the school from one (a platform sample or another of the school's), with its own code to choose.
 */
export function draftFromTemplate(template: Template, mode: "version" | "copy"): TemplateDraft {
  return {
    code: mode === "version" ? template.code : "",
    locked: mode === "version",
    planLevel: template.planLevel,
    names: { ...template.name },
    fields: template.fields.map((f) => ({
      id: ++fieldId,
      key: f.key,
      type: f.type,
      required: f.required,
      maxLength: String(f.maxLength),
      labels: { ...f.label },
    })),
  };
}

/** An upper-case code the API takes: letters, digits and underscores, starting with a letter. */
export function normalizeCode(typed: string): string {
  return typed.trim().toUpperCase().replace(/[\s-]+/g, "_").replace(/[^A-Z0-9_]/g, "");
}

export type TemplateProblem =
  | { kind: "code" }
  | { kind: "name" }
  | { kind: "nameTooLong" }
  | { kind: "noFields" }
  | { kind: "tooManyFields" }
  | { kind: "label"; fieldId: number }
  | { kind: "labelTooLong"; fieldId: number }
  | { kind: "maxLength"; fieldId: number };

const textLength = (text: string) => [...text.trim()].length;
const filled = (map: Record<string, string>) => Object.values(map).some((v) => v.trim() !== "");
const tooLong = (map: Record<string, string>) => Object.values(map).some((v) => textLength(v) > TEMPLATE_LIMITS.label);
const validLength = (typed: string) => {
  if (!/^\d{1,5}$/.test(typed.trim())) return false;
  const n = Number(typed);
  return n >= TEMPLATE_LIMITS.maxLengthMin && n <= TEMPLATE_LIMITS.maxLengthMax;
};

/** What the API would refuse, so the form can say it beside the field. At least one language is needed for a name and for every heading. */
export function templateProblems(draft: TemplateDraft): TemplateProblem[] {
  const out: TemplateProblem[] = [];
  if (!CODE_PATTERN.test(draft.code)) out.push({ kind: "code" });
  if (!filled(draft.names)) out.push({ kind: "name" });
  else if (tooLong(draft.names)) out.push({ kind: "nameTooLong" });
  if (draft.fields.length === 0) out.push({ kind: "noFields" });
  if (draft.fields.length > TEMPLATE_LIMITS.fieldsMax) out.push({ kind: "tooManyFields" });
  for (const field of draft.fields) {
    if (!filled(field.labels)) out.push({ kind: "label", fieldId: field.id });
    else if (tooLong(field.labels)) out.push({ kind: "labelTooLong", fieldId: field.id });
    if (!validLength(field.maxLength)) out.push({ kind: "maxLength", fieldId: field.id });
  }
  return out;
}

const compact = (map: Record<string, string>): Record<string, string> => {
  const out: Record<string, string> = {};
  for (const [language, text] of Object.entries(map)) if (text.trim() !== "") out[language] = text.trim();
  return out;
};

export function buildTemplateBody(draft: TemplateDraft): SchoolTemplateRequest {
  return {
    code: draft.code,
    planLevel: draft.planLevel,
    name: compact(draft.names),
    fields: draft.fields.map((f) => ({
      key: f.key,
      type: f.type,
      required: f.required,
      maxLength: Number(f.maxLength),
      label: compact(f.labels),
    })),
  };
}

/** Moves a section one place up (-1) or down (1); the list is returned as it was when it cannot move. */
export function moveField<T>(items: readonly T[], index: number, by: -1 | 1): T[] {
  const target = index + by;
  if (index < 0 || index >= items.length || target < 0 || target >= items.length) return [...items];
  const next = [...items];
  const [moved] = next.splice(index, 1);
  next.splice(target, 0, moved!);
  return next;
}

/** The school's own formats (the API lists the active ones the school may use: its own and those it shares with others). */
export function ownTemplates(templates: readonly Template[] | undefined): Template[] {
  return (templates ?? []).filter((t) => t.source === "SCHOOL");
}

export function sharedTemplates(templates: readonly Template[] | undefined): Template[] {
  return (templates ?? []).filter((t) => t.source !== "SCHOOL");
}

// --- reviewers -----------------------------------------------------------------------------------------------

export interface ReviewerGroup {
  /** Absent: every subject. */
  subjectId?: string;
  subjectName?: string;
  reviewers: LessonPlanReviewer[];
}

/** The appointments by the subject they cover: "every subject" first, then the subjects in the order the API sent them. */
export function groupReviewers(reviewers: readonly LessonPlanReviewer[] | undefined): ReviewerGroup[] {
  const all: ReviewerGroup = { reviewers: [] };
  const bySubject = new Map<string, ReviewerGroup>();
  for (const reviewer of reviewers ?? []) {
    if (!reviewer.subjectId) {
      all.reviewers.push(reviewer);
      continue;
    }
    const group = bySubject.get(reviewer.subjectId) ?? { subjectId: reviewer.subjectId, subjectName: reviewer.subjectName, reviewers: [] };
    group.reviewers.push(reviewer);
    bySubject.set(reviewer.subjectId, group);
  }
  return [...(all.reviewers.length > 0 ? [all] : []), ...bySubject.values()];
}

export interface ReviewerForm {
  userId: string;
  /** "" means every subject. */
  subjectId: string;
}

export const emptyReviewerForm = (): ReviewerForm => ({ userId: "", subjectId: "" });

export function reviewerProblem(form: ReviewerForm): "person" | null {
  return form.userId === "" ? "person" : null;
}

export function buildReviewerBody(form: ReviewerForm): { userId: string; subjectId?: string } {
  return { userId: form.userId, ...(form.subjectId ? { subjectId: form.subjectId } : {}) };
}

/** Whether somebody already holds exactly this appointment (the API answers 409 for it; the form says so first). */
export function alreadyAppointed(reviewers: readonly LessonPlanReviewer[] | undefined, form: ReviewerForm): boolean {
  return (reviewers ?? []).some((r) => r.userId === form.userId && (r.subjectId ?? "") === form.subjectId);
}
