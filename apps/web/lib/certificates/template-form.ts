import {
  CERTIFICATE_DESIGNS,
  CERTIFICATE_ORIENTATIONS,
  CERTIFICATE_PAGE_SIZES,
  CERTIFICATE_PALETTES,
  certificateColors,
  type CertificateDesign,
  type CertificateOptionsInput,
  type CertificateOrientation,
  type CertificatePageSize,
  type CertificatePalette,
} from "@school/certificates";
import { designOf, orientationOf, pageSizeOf, paletteOf } from "@school/certificates";
import type { CertificateTemplate, CreateCertificateTemplate, UpdateCertificateTemplate } from "./queries";

/**
 * The template editor's form and its two directions: from a saved template into text fields, and from the fields into the body
 * of a create or a change. Pure. The limits are those of docs/Certificate_Rules.md C4 (the API checks them again).
 */

export const LIMITS = { name: 80, headline: 80, presented: 120, closing: 240, signatureName: 80, signatureTitle: 80, signatures: 2 } as const;

export { CERTIFICATE_DESIGNS, CERTIFICATE_ORIENTATIONS, CERTIFICATE_PAGE_SIZES, CERTIFICATE_PALETTES };

export const OPTION_KEYS = ["showLogo", "showSchoolName", "showBadgeIcon", "showBadgeDescription", "showDate"] as const satisfies readonly (keyof CertificateOptionsInput)[];
export type OptionKey = (typeof OPTION_KEYS)[number];

/** What a template shows when the school chooses nothing (the built-in defaults of the rule book). */
export const DEFAULT_OPTIONS: CertificateOptionsInput = { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: true };

export interface TextFields {
  headline: string;
  presented: string;
  closing: string;
}

export interface SignatureForm {
  name: string;
  /** language code to title */
  titles: Record<string, string>;
  artId: string | null;
}

export interface TemplateForm {
  name: string;
  design: CertificateDesign;
  palette: CertificatePalette;
  pageSize: CertificatePageSize;
  orientation: CertificateOrientation;
  /** language code to the three texts (empty = the catalog's sentence at print time) */
  texts: Record<string, TextFields>;
  options: CertificateOptionsInput;
  backgroundArtId: string | null;
  emblemArtId: string | null;
  signatures: SignatureForm[];
  isDefault: boolean;
  active: boolean;
  badgeIds: string[];
}

export function emptyForm(): TemplateForm {
  return {
    name: "",
    design: "CLASSIC",
    palette: "GRAPE",
    pageSize: "A4",
    orientation: "LANDSCAPE",
    texts: {},
    options: { ...DEFAULT_OPTIONS },
    backgroundArtId: null,
    emblemArtId: null,
    signatures: [],
    isDefault: false,
    active: true,
    badgeIds: [],
  };
}

export const emptyTexts = (): TextFields => ({ headline: "", presented: "", closing: "" });

export function formFromTemplate(template: CertificateTemplate): TemplateForm {
  const options = { ...DEFAULT_OPTIONS };
  for (const key of OPTION_KEYS) if (typeof template.options[key] === "boolean") options[key] = template.options[key];
  return {
    name: template.name,
    design: designOf(template.design),
    palette: paletteOf(template.palette),
    pageSize: pageSizeOf(template.pageSize),
    orientation: orientationOf(template.orientation),
    texts: Object.fromEntries(Object.entries(template.texts).map(([language, t]) => [language, { headline: t.headline ?? "", presented: t.presented ?? "", closing: t.closing ?? "" }])),
    options,
    backgroundArtId: template.backgroundArtId ?? null,
    emblemArtId: template.emblemArtId ?? null,
    signatures: [...template.signatures]
      .sort((a, b) => a.position - b.position)
      .map((s) => ({ name: s.name, titles: { ...s.titles }, artId: s.artId ?? null })),
    isDefault: template.isDefault,
    active: template.active,
    badgeIds: [...template.badgeIds],
  };
}

/** What is wrong with a field, as the catalog's `errors.<field>.<problem>` keys. */
export interface TemplateErrors {
  name?: "required" | "tooLong";
  headline?: "tooLong";
  presented?: "tooLong";
  closing?: "tooLong";
  signatureName?: "required" | "tooLong";
  signatureTitle?: "tooLong";
  signatures?: "tooMany";
}

const len = (value: string) => [...value.trim()].length;

/** The texts per language without empty ones: an empty text is the catalog's sentence at print time, so it is not sent. */
export function compactTextFields(texts: TemplateForm["texts"]): NonNullable<CreateCertificateTemplate["texts"]> {
  const out: Record<string, Record<string, string>> = {};
  for (const [language, t] of Object.entries(texts)) {
    const entry: Record<string, string> = {};
    for (const key of ["headline", "presented", "closing"] as const) {
      // The sheet writes each line on one line (white space runs collapse), so that is what is saved.
      const value = t[key].replace(/\s+/g, " ").trim();
      if (value) entry[key] = value;
    }
    if (Object.keys(entry).length > 0) out[language] = entry;
  }
  return out;
}

export function parseTemplateForm(form: TemplateForm): { ok: true; body: CreateCertificateTemplate } | { ok: false; errors: TemplateErrors } {
  const errors: TemplateErrors = {};
  const name = form.name.trim();
  if (!name) errors.name = "required";
  else if (len(name) > LIMITS.name) errors.name = "tooLong";
  for (const t of Object.values(form.texts)) {
    if (len(t.headline) > LIMITS.headline) errors.headline = "tooLong";
    if (len(t.presented) > LIMITS.presented) errors.presented = "tooLong";
    if (len(t.closing) > LIMITS.closing) errors.closing = "tooLong";
  }
  if (form.signatures.length > LIMITS.signatures) errors.signatures = "tooMany";
  for (const s of form.signatures) {
    if (!s.name.trim()) errors.signatureName = "required";
    else if (len(s.name) > LIMITS.signatureName) errors.signatureName = "tooLong";
    if (Object.values(s.titles).some((title) => len(title) > LIMITS.signatureTitle)) errors.signatureTitle = "tooLong";
  }
  if (Object.keys(errors).length > 0) return { ok: false, errors };
  return {
    ok: true,
    body: {
      name,
      design: form.design,
      palette: form.palette,
      pageSize: form.pageSize,
      orientation: form.orientation,
      texts: compactTextFields(form.texts),
      options: { ...form.options },
      ...(form.backgroundArtId ? { backgroundArtId: form.backgroundArtId } : {}),
      ...(form.emblemArtId ? { emblemArtId: form.emblemArtId } : {}),
      signatures: form.signatures.map((s) => ({
        name: s.name.trim(),
        titles: Object.fromEntries(Object.entries(s.titles).map(([language, title]) => [language, title.trim()] as const).filter(([, title]) => title)),
        ...(s.artId ? { artId: s.artId } : {}),
      })),
      // An inactive template is never the default (the API refuses it).
      isDefault: form.isDefault && form.active,
      badgeIds: form.badgeIds,
    },
  };
}

/**
 * The change of a saved template. The whole editor state is sent (texts, options, signatures and badges replace the saved
 * value as a whole); a cleared background or emblem is `clearBackground` / `clearEmblem` (a null cannot be told from absent).
 */
export function updateFromForm(body: CreateCertificateTemplate, form: TemplateForm): UpdateCertificateTemplate {
  const { backgroundArtId, emblemArtId, ...rest } = body;
  return {
    ...rest,
    active: form.active,
    isDefault: form.isDefault && form.active,
    ...(backgroundArtId ? { backgroundArtId } : { clearBackground: true }),
    ...(emblemArtId ? { emblemArtId } : { clearEmblem: true }),
  };
}

/** The accent colour of each palette, for the swatches (the design tokens' own shades, never a free colour). */
export const PALETTE_SWATCHES: Record<CertificatePalette, string> = Object.fromEntries(CERTIFICATE_PALETTES.map((p) => [p, certificateColors(p).accent])) as Record<CertificatePalette, string>;

export function paletteOfSwatch(hex: string): CertificatePalette {
  const found = CERTIFICATE_PALETTES.find((p) => PALETTE_SWATCHES[p].toLowerCase() === hex.toLowerCase());
  return found ?? "GRAPE";
}

/** For each badge, the template (other than `except`) that already uses it: choosing it for this template moves it. */
export function badgeOwners(templates: readonly CertificateTemplate[], except: string | null): Map<string, CertificateTemplate> {
  const out = new Map<string, CertificateTemplate>();
  for (const template of templates) {
    if (template.id === except) continue;
    for (const badgeId of template.badgeIds) out.set(badgeId, template);
  }
  return out;
}

/** The languages to offer text fields for: the school's, then any other language the saved template already has texts in. */
export function templateLanguages(schoolLanguages: readonly string[], form: TemplateForm): string[] {
  const out = [...schoolLanguages];
  const extra = [...Object.keys(form.texts), ...form.signatures.flatMap((s) => Object.keys(s.titles))];
  for (const code of extra) if (!out.includes(code)) out.push(code);
  return out;
}
