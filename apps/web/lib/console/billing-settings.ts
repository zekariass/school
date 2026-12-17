/**
 * The numeric settings of the tutor listing and the directory (`tutor_listing.*`, `tutor_directory.*`) as the billing screen edits
 * them: a whole number of days or a limit, or a short list of days ("7, 1"). The ranges (floors and ceilings) are read from each
 * setting's definition (`valueSchema`), never written here: the API checks every value again and its sentence is shown.
 */
import type { components } from "@school/api-client";

type Definition = components["schemas"]["SettingDefinitionResponse"];

/** The prefixes of the settings this screen edits (the directory's on/off switch is a boolean and lives on the settings page). */
/** M31 added the school plans' numbers (`school_billing.*`; its on/off switch is a boolean and also lives on the settings page). */
export const BILLING_SETTING_PREFIXES = ["tutor_listing.", "tutor_directory.", "school_billing."] as const;

/** The order the settings are shown in: the listing's lifecycle first (trial, grace, reminders, invoice), then the directory's limits. */
export const SETTING_ORDER = [
  "tutor_listing.trial_days",
  "tutor_listing.grace_days",
  "tutor_listing.renewal_reminder_days",
  "tutor_listing.grace_reminder_days",
  "tutor_listing.invoice_valid_days",
  "tutor_directory.search_per_hour",
  "tutor_directory.search_per_day",
  "tutor_directory.profile_reads_per_hour",
  "school_billing.trial_days",
  "school_billing.grace_days",
  "school_billing.renewal_reminder_days",
  "school_billing.grace_reminder_days",
  "school_billing.invoice_valid_days",
] as const;

export type SettingSpec =
  | { kind: "integer"; min?: number; max?: number }
  | { kind: "integerList"; min?: number; max?: number; minItems?: number; maxItems?: number };

function record(value: unknown): Record<string, unknown> | null {
  return typeof value === "object" && value !== null && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}
const num = (value: unknown) => (typeof value === "number" ? value : undefined);

/** The editor of a definition, or null when it is not a number or a list of numbers (it stays on the generic settings page). */
export function specOf(valueSchema: unknown): SettingSpec | null {
  const schema = record(valueSchema);
  if (!schema) return null;
  if (schema.type === "integer") return { kind: "integer", min: num(schema.minimum), max: num(schema.maximum) };
  if (schema.type === "array") {
    const items = record(schema.items);
    if (!items || items.type !== "integer") return null;
    return {
      kind: "integerList",
      min: num(items.minimum),
      max: num(items.maximum),
      minItems: num(schema.minItems),
      maxItems: num(schema.maxItems),
    };
  }
  return null;
}

/** The definitions this screen shows, each with its editor: the known ones in `SETTING_ORDER`, any other numeric `tutor_*` setting after them in the API's order. */
export function billingSettings(definitions: readonly Definition[]): Array<{ definition: Definition; spec: SettingSpec }> {
  const out: Array<{ definition: Definition; spec: SettingSpec }> = [];
  for (const definition of definitions) {
    if (!BILLING_SETTING_PREFIXES.some((prefix) => definition.key.startsWith(prefix))) continue;
    if (!definition.allowedScopes.includes("PLATFORM") && !definition.allowedScopes.includes("COUNTRY")) continue;
    const spec = specOf(definition.valueSchema);
    if (spec) out.push({ definition, spec });
  }
  const rank = (key: string) => {
    const i = (SETTING_ORDER as readonly string[]).indexOf(key);
    return i < 0 ? SETTING_ORDER.length : i;
  };
  // Array#sort is stable: the unknown ones keep the API's order.
  return out.sort((a, b) => rank(a.definition.key) - rank(b.definition.key));
}

/** The text of a stored value in the editor: "14", or "7, 1" for a list. */
export function valueToText(spec: SettingSpec, value: unknown): string {
  if (spec.kind === "integer") return typeof value === "number" ? String(value) : "";
  return Array.isArray(value) ? value.join(", ") : "";
}

export type ParsedSetting = { ok: true; value: number | number[] } | { ok: false; problem: "notNumber" | "range" | "count" | "duplicate" };

const WHOLE = /^-?\d+$/;

/** The value for typed text, or what is wrong with it. Whole numbers only; a list is separated by commas or spaces and may be empty when the definition allows it. */
export function parseSettingText(spec: SettingSpec, text: string): ParsedSetting {
  const inRange = (n: number) => (spec.min === undefined || n >= spec.min) && (spec.max === undefined || n <= spec.max);
  if (spec.kind === "integer") {
    const trimmed = text.trim();
    if (!WHOLE.test(trimmed)) return { ok: false, problem: "notNumber" };
    const n = Number(trimmed);
    if (!Number.isSafeInteger(n)) return { ok: false, problem: "notNumber" };
    return inRange(n) ? { ok: true, value: n } : { ok: false, problem: "range" };
  }
  const parts = text.split(/[\s,;]+/).filter((p) => p !== "");
  if (!parts.every((p) => WHOLE.test(p))) return { ok: false, problem: "notNumber" };
  const values = parts.map(Number);
  if (!values.every((n) => Number.isSafeInteger(n))) return { ok: false, problem: "notNumber" };
  if (!values.every(inRange)) return { ok: false, problem: "range" };
  if ((spec.minItems !== undefined && values.length < spec.minItems) || (spec.maxItems !== undefined && values.length > spec.maxItems)) {
    return { ok: false, problem: "count" };
  }
  if (new Set(values).size !== values.length) return { ok: false, problem: "duplicate" };
  return { ok: true, value: values };
}

/** True when typed text means a different value than the stored one (so Save is offered only then). */
export function isChanged(spec: SettingSpec, text: string, stored: unknown): boolean {
  const parsed = parseSettingText(spec, text);
  if (!parsed.ok) return text.trim() !== valueToText(spec, stored);
  return JSON.stringify(parsed.value) !== JSON.stringify(stored);
}
