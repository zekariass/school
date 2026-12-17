/**
 * Editable tutor verification requirements (D51, extended by D58 and U-62): pure logic of the console screen. The API stays the authority
 * (the last mandatory document, the document a minors rule needs, a code already taken, the permission): this only prepares requests and numbers.
 */
import type { components } from "@school/api-client";
import { DEFAULT_LOCALE } from "@school/i18n/locales";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

type S = components["schemas"];

/** One requirement of a country, every field present. A retired one (`active` false) is asked of nobody and kept for the record. */
export interface Requirement {
  code: string;
  name: string;
  mandatory: boolean;
  requiresDocument: boolean;
  requiredForMinors: boolean;
  sortOrder: number;
  /** How many months an accepted document counts; null: it never expires. */
  validityMonths: number | null;
  active: boolean;
  /** When it was retired (an instant), null while active. */
  retiredAt: string | null;
  names: Record<string, string>;
}

/** The highest sort order the API accepts (a 16-bit column). */
export const MAX_SORT_ORDER = 32767;

export type RequirementPatch = {
  code: string;
  body: { mandatory?: boolean; requiredForMinors?: boolean; sortOrder?: number; validityMonths?: number; clearValidity?: boolean };
};

/** A country's requirements are not private data; they stay in memory for a minute after the screen is left. */
export const REQUIREMENTS_GC_MS = 60_000;

export const requirementKeys = {
  all: ["console", "tutor-requirements"] as const,
  list: (country: string) => ["console", "tutor-requirements", country] as const,
};

export function normalizeRequirement(row: S["TutorRequirementPolicyView"]): Requirement {
  return {
    code: row.code ?? "",
    name: row.name ?? row.code ?? "",
    mandatory: row.mandatory === true,
    requiresDocument: row.requiresDocument === true,
    requiredForMinors: row.requiredForMinors === true,
    sortOrder: row.sortOrder ?? 0,
    validityMonths: row.validityMonths ?? null,
    // A row without the flag is an active one (the API always sends it).
    active: row.active !== false,
    retiredAt: row.retiredAt ?? null,
    names: row.names ?? {},
  };
}

const api = () => getBrowserApi();

export async function fetchRequirements(countryCode: string): Promise<Requirement[]> {
  const rows = unwrap(
    await api().GET("/api/v1/platform/tutors/requirements/{countryCode}", { params: { path: { countryCode } } }),
  );
  return rows.map(normalizeRequirement);
}

export async function patchRequirement(countryCode: string, patch: RequirementPatch): Promise<Requirement> {
  return normalizeRequirement(
    unwrap(
      await api().PATCH("/api/v1/platform/tutors/requirements/{countryCode}/{requirementCode}", {
        params: { path: { countryCode, requirementCode: patch.code } },
        body: patch.body,
      }),
    ),
  );
}

export async function createRequirement(countryCode: string, body: S["TutorRequirementCreateRequest"], idempotencyKey: string): Promise<Requirement> {
  return normalizeRequirement(
    unwrap(
      await api().POST("/api/v1/platform/tutors/requirements/{countryCode}", {
        params: { path: { countryCode } },
        body,
        headers: { "Idempotency-Key": idempotencyKey },
      }),
    ),
  );
}

/** Retiring and restoring are repeatable by themselves (a second call changes nothing): no `Idempotency-Key`. */
export async function retireRequirement(countryCode: string, requirementCode: string): Promise<Requirement> {
  return normalizeRequirement(
    unwrap(
      await api().POST("/api/v1/platform/tutors/requirements/{countryCode}/{requirementCode}/retire", {
        params: { path: { countryCode, requirementCode } },
      }),
    ),
  );
}

export async function restoreRequirement(countryCode: string, requirementCode: string): Promise<Requirement> {
  return normalizeRequirement(
    unwrap(
      await api().POST("/api/v1/platform/tutors/requirements/{countryCode}/{requirementCode}/restore", {
        params: { path: { countryCode, requirementCode } },
      }),
    ),
  );
}

/** Patches one after the other (not atomic: the caller refetches whatever happened). */
export async function applyPatches(countryCode: string, patches: readonly RequirementPatch[]): Promise<void> {
  for (const patch of patches) await patchRequirement(countryCode, patch);
}

/** The listing order the API uses (active requirements first, then sort order, then code). */
export function inListingOrder(rows: readonly Requirement[]): Requirement[] {
  return [...rows].sort(
    (a, b) => Number(b.active) - Number(a.active) || a.sortOrder - b.sortOrder || (a.code < b.code ? -1 : a.code > b.code ? 1 : 0),
  );
}

/** The requirements tutors are asked for, in order; moving only ever concerns these. */
export function activeRequirements(rows: readonly Requirement[]): Requirement[] {
  return inListingOrder(rows).filter((r) => r.active);
}

/** The retired ones: kept for the record, asked of nobody. */
export function retiredRequirements(rows: readonly Requirement[]): Requirement[] {
  return inListingOrder(rows).filter((r) => !r.active);
}

export type Direction = "up" | "down";

/** Whether the requirement at `index` has a neighbour in that direction. */
export function canMove(count: number, index: number, direction: Direction): boolean {
  return direction === "up" ? index > 0 : index >= 0 && index < count - 1;
}

/**
 * The edits that move a requirement one place. With two different sort orders the two neighbours swap them (two edits); when they
 * tie, every row that is not yet at its position takes position + 1 (the list is then numbered 1..n, the fewest edits that leave an
 * unambiguous order). Only active requirements are moved.
 */
export function planMove(rows: readonly Requirement[], code: string, direction: Direction): RequirementPatch[] {
  const ordered = activeRequirements(rows);
  const index = ordered.findIndex((r) => r.code === code);
  if (index < 0 || !canMove(ordered.length, index, direction)) return [];
  const other = direction === "up" ? index - 1 : index + 1;
  const a = ordered[index]!;
  const b = ordered[other]!;
  if (a.sortOrder !== b.sortOrder) {
    return [
      { code: a.code, body: { sortOrder: b.sortOrder } },
      { code: b.code, body: { sortOrder: a.sortOrder } },
    ];
  }
  const next = [...ordered];
  next[index] = b;
  next[other] = a;
  const patches: RequirementPatch[] = [];
  next.forEach((row, i) => {
    const wanted = i + 1;
    if (row.sortOrder !== wanted && wanted <= MAX_SORT_ORDER) patches.push({ code: row.code, body: { sortOrder: wanted } });
  });
  return patches;
}

export interface RequirementsSummary {
  total: number;
  mandatory: number;
  requiredForMinors: number;
  /** Mandatory and asking for a document: the rows the API never lets a country run out of. */
  mandatoryDocuments: number;
}

/** The summary counts the requirements that apply (a retired one counts for nothing). */
export function summarizeRequirements(all: readonly Requirement[]): RequirementsSummary {
  const rows = all.filter((r) => r.active);
  return {
    total: rows.length,
    mandatory: rows.filter((r) => r.mandatory).length,
    requiredForMinors: rows.filter((r) => r.requiredForMinors).length,
    mandatoryDocuments: rows.filter((r) => r.mandatory && r.requiresDocument).length,
  };
}

/** A requirement that asks for no document cannot be required before teaching children (the API refuses it); it can only be switched off. */
export function minorsSwitchDisabled(row: Requirement): boolean {
  return !row.requiresDocument && !row.requiredForMinors;
}

// --- adding a requirement and its validity period ----------------------------------------------------------------------

/** The longest validity the API accepts (ten years), the code format of a requirement and the longest name. */
export const MAX_VALIDITY_MONTHS = 120;
export const CODE_PATTERN = /^[A-Z][A-Z0-9_]{1,39}$/;
export const NAME_MAX = 120;

/** What the "Add requirement" dialog holds. `names` is keyed by language code; the default language is required. */
export interface RequirementDraft {
  code: string;
  /** True once the person typed in the code field: the code then stops following the name. */
  codeEdited: boolean;
  names: Record<string, string>;
  requiresDocument: boolean;
  mandatory: boolean;
  requiredForMinors: boolean;
  /** Months as typed; empty: never expires. */
  validity: string;
}

export function emptyDraft(): RequirementDraft {
  return { code: "", codeEdited: false, names: {}, requiresDocument: true, mandatory: false, requiredForMinors: false, validity: "" };
}

/** A code from the name: capitals, digits and underscores, starting with a letter, at most 40 characters (empty when nothing fits). */
export function suggestCode(name: string): string {
  const letters = name
    .normalize("NFKD")
    .replace(/[̀-ͯ]/g, "")
    .replace(/[^A-Za-z0-9]+/g, "_")
    .toUpperCase()
    .replace(/^_+|_+$/g, "");
  return letters.replace(/^[0-9_]+/, "").slice(0, 40).replace(/_+$/, "");
}

/** Months as typed: empty means none, a whole number from 1 to 120 is a period, anything else is invalid. */
export function parseValidity(text: string): number | null | "invalid" {
  const value = text.trim();
  if (value === "") return null;
  if (!/^\d{1,3}$/.test(value)) return "invalid";
  const months = Number(value);
  return months >= 1 && months <= MAX_VALIDITY_MONTHS ? months : "invalid";
}

export type DraftField = "code" | "name" | "validity" | "minors";
export type DraftProblem = "codeInvalid" | "codeTaken" | "nameRequired" | "nameTooLong" | "validityInvalid" | "needsDocument";

/** What is wrong with the draft before it is sent (the API checks again and has the last word). */
export function draftProblems(draft: RequirementDraft, takenCodes: readonly string[]): Partial<Record<DraftField, DraftProblem>> {
  const problems: Partial<Record<DraftField, DraftProblem>> = {};
  const code = draft.code.trim();
  if (!CODE_PATTERN.test(code)) problems.code = "codeInvalid";
  else if (takenCodes.includes(code)) problems.code = "codeTaken";
  const main = (draft.names[DEFAULT_LOCALE] ?? "").trim();
  if (main === "") problems.name = "nameRequired";
  else if (Object.values(draft.names).some((n) => n.trim().length > NAME_MAX)) problems.name = "nameTooLong";
  const validity = parseValidity(draft.validity);
  if (validity === "invalid") problems.validity = "validityInvalid";
  else if (!draft.requiresDocument && validity !== null) problems.validity = "needsDocument";
  if (!draft.requiresDocument && draft.requiredForMinors) problems.minors = "needsDocument";
  return problems;
}

/** The request for a draft that has no problems: only the names that were filled in, the validity only when set. */
export function toCreateBody(draft: RequirementDraft): S["TutorRequirementCreateRequest"] {
  const names: Record<string, string> = {};
  for (const [language, text] of Object.entries(draft.names)) {
    if (text.trim() !== "") names[language] = text.trim();
  }
  const validity = parseValidity(draft.validity);
  return {
    code: draft.code.trim(),
    names,
    requiresDocument: draft.requiresDocument,
    mandatory: draft.mandatory,
    requiredForMinors: draft.requiredForMinors,
    ...(typeof validity === "number" ? { validityMonths: validity } : {}),
  };
}

/** The edit that sets a row's validity from the field's text (empty clears it); null when nothing changed or the text is invalid. */
export function validityPatch(row: Requirement, text: string): RequirementPatch | null {
  const validity = parseValidity(text);
  if (validity === "invalid" || validity === row.validityMonths) return null;
  return { code: row.code, body: validity === null ? { clearValidity: true } : { validityMonths: validity } };
}
