/**
 * Editable tutor verification requirements (D51, extended by D58): pure logic of the console screen. The API stays the authority
 * (the last mandatory document, the document a minors rule needs, the permission): this only prepares requests and numbers.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

type S = components["schemas"];

/** One requirement of a country, every field present. */
export interface Requirement {
  code: string;
  name: string;
  mandatory: boolean;
  requiresDocument: boolean;
  requiredForMinors: boolean;
  sortOrder: number;
}

/** The highest sort order the API accepts (a 16-bit column). */
export const MAX_SORT_ORDER = 32767;

export type RequirementPatch = { code: string; body: { mandatory?: boolean; requiredForMinors?: boolean; sortOrder?: number } };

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

/** Patches one after the other (not atomic: the caller refetches whatever happened). */
export async function applyPatches(countryCode: string, patches: readonly RequirementPatch[]): Promise<void> {
  for (const patch of patches) await patchRequirement(countryCode, patch);
}

/** The listing order the API uses (sort order, then code). */
export function inListingOrder(rows: readonly Requirement[]): Requirement[] {
  return [...rows].sort((a, b) => a.sortOrder - b.sortOrder || (a.code < b.code ? -1 : a.code > b.code ? 1 : 0));
}

export type Direction = "up" | "down";

/** Whether the requirement at `index` has a neighbour in that direction. */
export function canMove(count: number, index: number, direction: Direction): boolean {
  return direction === "up" ? index > 0 : index >= 0 && index < count - 1;
}

/**
 * The edits that move a requirement one place. With two different sort orders the two neighbours swap them (two edits); when they
 * tie, every row that is not yet at its position takes position + 1 (the list is then numbered 1..n, the fewest edits that leave an
 * unambiguous order).
 */
export function planMove(rows: readonly Requirement[], code: string, direction: Direction): RequirementPatch[] {
  const ordered = inListingOrder(rows);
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

export function summarizeRequirements(rows: readonly Requirement[]): RequirementsSummary {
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
