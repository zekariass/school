import { LIMITS, type PlatformVersion, type UpdateVersion, type VersionStatus } from "./types";

/**
 * What can be done to a version at each status (the API's rules, `curriculum/package-info.java`): the content of an ACTIVE
 * or RETIRED version is immutable (a new version is a clone), an ACTIVE one keeps only its name, provenance and the end of
 * its effective window editable, a RETIRED one nothing, and only a DRAFT is imported into, activated or deleted. This only
 * decides which controls are shown; the API decides again on every call.
 */
export interface VersionRules {
  editContent: boolean;
  import: boolean;
  activate: boolean;
  retire: boolean;
  remove: boolean;
  clone: boolean;
  /** The detail fields that may still change. */
  detailFields: readonly DetailField[];
  /** The `console.curriculum.readOnly.*` key that says why the content is read-only, or null for a DRAFT. */
  readOnlyReason: "ACTIVE" | "RETIRED" | null;
}

export type DetailField = "name" | "versionLabel" | "effectiveFrom" | "effectiveTo" | "source" | "owner" | "license";

const ALL_FIELDS: readonly DetailField[] = ["name", "versionLabel", "effectiveFrom", "effectiveTo", "source", "owner", "license"];
const ACTIVE_FIELDS: readonly DetailField[] = ["name", "effectiveTo", "source", "owner", "license"];

export function versionRules(status: VersionStatus | string): VersionRules {
  const draft = status === "DRAFT";
  const active = status === "ACTIVE";
  return {
    editContent: draft,
    import: draft,
    activate: draft,
    retire: active,
    remove: draft,
    clone: status === "DRAFT" || status === "ACTIVE" || status === "RETIRED",
    detailFields: draft ? ALL_FIELDS : active ? ACTIVE_FIELDS : [],
    readOnlyReason: draft ? null : active ? "ACTIVE" : "RETIRED",
  };
}

/** A draft can be activated once it has at least one level, one subject and one objective (the API says the same). */
export function activationBlock(version: Pick<PlatformVersion, "status" | "levelCount" | "subjectCount" | "objectiveCount">): "empty" | null {
  if (version.status !== "DRAFT") return null;
  return version.levelCount > 0 && version.subjectCount > 0 && version.objectiveCount > 0 ? null : "empty";
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** True for a real calendar date written `YYYY-MM-DD`. */
export function isIsoDate(value: string): boolean {
  if (!ISO_DATE.test(value)) return false;
  const [y, m, d] = value.split("-").map(Number) as [number, number, number];
  const date = new Date(Date.UTC(y, m - 1, d));
  return date.getUTCFullYear() === y && date.getUTCMonth() === m - 1 && date.getUTCDate() === d;
}

export interface VersionFormValues {
  name: string;
  versionLabel: string;
  effectiveFrom: string;
  effectiveTo: string;
  source: string;
  owner: string;
  license: string;
}

export type VersionFormErrors = Partial<Record<DetailField, "required" | "tooLong" | "invalidDate" | "endBeforeStart">>;

/** The form's own checks (the API decides again). Only the fields in `fields` are checked. */
export function validateVersionForm(values: VersionFormValues, fields: readonly DetailField[] = ALL_FIELDS): VersionFormErrors {
  const errors: VersionFormErrors = {};
  const has = (f: DetailField) => fields.includes(f);
  const length = (text: string) => [...text.trim()].length;
  if (has("name")) {
    if (length(values.name) === 0) errors.name = "required";
    else if (length(values.name) > LIMITS.versionName) errors.name = "tooLong";
  }
  if (has("versionLabel")) {
    if (length(values.versionLabel) === 0) errors.versionLabel = "required";
    else if (length(values.versionLabel) > LIMITS.versionLabel) errors.versionLabel = "tooLong";
  }
  if (has("effectiveFrom")) {
    if (!values.effectiveFrom) errors.effectiveFrom = "required";
    else if (!isIsoDate(values.effectiveFrom)) errors.effectiveFrom = "invalidDate";
  }
  if (has("effectiveTo") && values.effectiveTo) {
    if (!isIsoDate(values.effectiveTo)) errors.effectiveTo = "invalidDate";
    else if (values.effectiveFrom && isIsoDate(values.effectiveFrom) && values.effectiveTo < values.effectiveFrom) errors.effectiveTo = "endBeforeStart";
  }
  if (has("source") && length(values.source) > LIMITS.source) errors.source = "tooLong";
  if (has("owner") && length(values.owner) > LIMITS.owner) errors.owner = "tooLong";
  if (has("license") && length(values.license) > LIMITS.license) errors.license = "tooLong";
  return errors;
}

/** The request of a patch: only the fields that changed (and may change), never a field the status forbids. */
export function versionPatch(before: PlatformVersion, values: VersionFormValues, fields: readonly DetailField[]): UpdateVersion {
  const body: UpdateVersion = { expectedVersion: before.rowVersion };
  const trimmed = (s: string) => s.trim();
  if (fields.includes("name") && trimmed(values.name) !== before.name) body.name = trimmed(values.name);
  if (fields.includes("versionLabel") && trimmed(values.versionLabel) !== before.versionLabel) body.versionLabel = trimmed(values.versionLabel);
  if (fields.includes("effectiveFrom") && values.effectiveFrom !== before.effectiveFrom) body.effectiveFrom = values.effectiveFrom;
  if (fields.includes("effectiveTo")) {
    if (values.effectiveTo && values.effectiveTo !== (before.effectiveTo ?? "")) body.effectiveTo = values.effectiveTo;
    else if (!values.effectiveTo && before.effectiveTo) body.openEnded = true;
  }
  for (const f of ["source", "owner", "license"] as const) {
    if (fields.includes(f) && trimmed(values[f]) !== (before[f] ?? "")) body[f] = trimmed(values[f]);
  }
  return body;
}

export function hasChanges(patch: UpdateVersion): boolean {
  return Object.keys(patch).some((k) => k !== "expectedVersion");
}

/** A code of a system: upper case letters, digits and underscores, 2 to 40. */
export function systemCodeValid(code: string): boolean {
  return /^[A-Z0-9_]{2,40}$/.test(code);
}

/** A code of a level or subject (`max` 40) or of a topic or objective (`max` 60). */
export function contentCodeValid(code: string, max: number): boolean {
  return new RegExp(`^[A-Za-z0-9._-]{1,${max}}$`).test(code);
}

/** The sequence a new row takes: one after the highest one that is there (the API wants a number). */
export function nextSequence(existing: readonly { sequence: number }[]): number {
  return existing.reduce((max, row) => Math.max(max, row.sequence), 0) + 1;
}

/** Levels and topics in their own order (sequence, then code). */
export function bySequence<T extends { sequence: number; code?: string | null }>(rows: readonly T[]): T[] {
  return [...rows].sort((a, b) => a.sequence - b.sequence || (a.code ?? "").localeCompare(b.code ?? ""));
}
