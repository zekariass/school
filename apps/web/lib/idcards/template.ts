import type { components } from "@school/api-client";
import type { CardSubjectType } from "./cards";

/**
 * ID card templates (M35 web), pure parts. A layout is a closed vocabulary the API validates (400 `idcard.template_invalid`):
 * the size, which fields are shown, an accent from the theme tokens and whether the school's logo is shown. There is no
 * free text, colour or URL, so the form offers choices only.
 */

type S = components["schemas"];

export type TemplateRequest = S["CreateIdCardTemplate"];
export type TemplatePatch = S["UpdateIdCardTemplate"];
type Template = S["IdCardTemplateView"];

export const FIELDS = ["NAME", "CLASS", "STUDENT_NUMBER", "JOB_TITLE", "CARD_NO", "VALID_UNTIL", "SCHOOL_NAME"] as const;
export type CardField = (typeof FIELDS)[number];
export const ACCENTS = ["PRIMARY", "ACCENT", "NEUTRAL"] as const;
export type Accent = (typeof ACCENTS)[number];
export const SIZES = ["CR80"] as const;
export type CardSize = (typeof SIZES)[number];

/** The fields that make sense for a kind of card (the student's class and number; the staff member's job title). */
export function fieldsFor(subjectType: CardSubjectType): readonly CardField[] {
  return subjectType === "STAFF" ? FIELDS.filter((f) => f !== "CLASS" && f !== "STUDENT_NUMBER") : FIELDS.filter((f) => f !== "JOB_TITLE");
}

/** What the API fills in when a layout is left empty. */
export function defaultFields(subjectType: CardSubjectType): CardField[] {
  return subjectType === "STAFF" ? ["NAME", "JOB_TITLE", "VALID_UNTIL"] : ["NAME", "CLASS", "STUDENT_NUMBER", "VALID_UNTIL"];
}

export interface Layout {
  size: CardSize;
  fields: CardField[];
  accent: Accent;
  showLogo: boolean;
}

const isField = (v: unknown): v is CardField => typeof v === "string" && (FIELDS as readonly string[]).includes(v);

/** Reads the layout the API stored; anything it does not know is dropped and the defaults fill in (the print never fails on an odd layout). */
export function readLayout(layout: Record<string, unknown> | undefined, subjectType: CardSubjectType): Layout {
  const raw = layout ?? {};
  const fields = Array.isArray(raw.fields) ? raw.fields.filter(isField) : defaultFields(subjectType);
  return {
    size: "CR80",
    fields: [...new Set(fields)],
    accent: (ACCENTS as readonly unknown[]).includes(raw.accent) ? (raw.accent as Accent) : "PRIMARY",
    showLogo: typeof raw.showLogo === "boolean" ? raw.showLogo : true,
  };
}

/** The layout of a card that has no template at hand (the defaults of its kind). */
export const fallbackLayout = (subjectType: CardSubjectType): Layout => readLayout(undefined, subjectType);

/** What the person edits in the template form. */
export interface TemplateForm {
  name: string;
  subjectType: CardSubjectType;
  validityMonths: string;
  fields: CardField[];
  accent: Accent;
  showLogo: boolean;
  showsPhoto: boolean;
  showsQr: boolean;
}

export const EMPTY_TEMPLATE: TemplateForm = {
  name: "",
  subjectType: "STUDENT",
  validityMonths: "12",
  fields: defaultFields("STUDENT"),
  accent: "PRIMARY",
  showLogo: true,
  showsPhoto: true,
  showsQr: true,
};

export const VALIDITY = { min: 1, max: 36, default: 12 } as const;
export const NAME_MAX = 80;

export interface TemplateErrors {
  name?: "required" | "long";
  validityMonths?: "range";
  fields?: "none";
}

export type TemplateParse = { ok: true; body: TemplateRequest } | { ok: false; errors: TemplateErrors };

const WHOLE = /^\d{1,2}$/;

export function parseTemplateForm(form: TemplateForm): TemplateParse {
  const errors: TemplateErrors = {};
  const name = form.name.trim();
  if (name === "") errors.name = "required";
  else if (name.length > NAME_MAX) errors.name = "long";
  const typed = form.validityMonths.trim();
  const months = typed === "" ? VALIDITY.default : WHOLE.test(typed) ? Number(typed) : Number.NaN;
  if (!(months >= VALIDITY.min && months <= VALIDITY.max)) errors.validityMonths = "range";
  if (form.fields.length === 0) errors.fields = "none";
  if (Object.keys(errors).length > 0) return { ok: false, errors };
  // Keep the fields in the vocabulary's order, so the same choice always prints in the same order.
  const fields = FIELDS.filter((f) => form.fields.includes(f));
  return {
    ok: true,
    body: {
      name,
      subjectType: form.subjectType,
      validityMonths: months,
      showsPhoto: form.showsPhoto,
      showsQr: form.showsQr,
      layout: { size: "CR80", fields, accent: form.accent, showLogo: form.showLogo },
    },
  };
}

export function formFromTemplate(template: Template): TemplateForm {
  const layout = readLayout(template.layout, template.subjectType);
  return {
    name: template.name,
    subjectType: template.subjectType,
    validityMonths: String(template.validityMonths),
    fields: layout.fields,
    accent: layout.accent,
    showLogo: layout.showLogo,
    showsPhoto: template.showsPhoto,
    showsQr: template.showsQr,
  };
}

/** The update request: the kind of card cannot change; everything else is sent (the API keeps what is equal). */
export function patchFromForm(parsed: TemplateRequest): TemplatePatch {
  return { name: parsed.name, validityMonths: parsed.validityMonths, showsPhoto: parsed.showsPhoto, showsQr: parsed.showsQr, layout: parsed.layout };
}

/** The soft token classes of an accent: theme tokens only (never a colour of the person's choice). */
export const ACCENT_CLASSES: Record<Accent, string> = {
  PRIMARY: "bg-primary text-primary-foreground",
  ACCENT: "bg-accent text-accent-foreground",
  NEUTRAL: "bg-muted text-foreground",
};

/** Whether a field is printed on the card of a template. */
export const showsField = (layout: Layout, field: CardField): boolean => layout.fields.includes(field);
