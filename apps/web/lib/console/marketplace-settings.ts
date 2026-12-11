/**
 * The marketplace's settings as the console edits them (M49w), through the platform settings API (`PUT`/`DELETE
 * /api/v1/platform/settings`) at platform or country scope. The editor of each setting comes from its definition's `valueSchema`
 * (a whole number, a list of whole numbers, a decimal that may be empty, a switch, a choice or a short code): floors, ceilings and
 * choices are the definition's, never written here, and the API checks every value again (and who may change it: money needs
 * `platform.tutoring.finance`, switches `platform.tutoring.manage`; its sentence is shown on the card).
 *
 * The keys are grouped into sections with words of their own. A key is shown only when the API defines it and allows the chosen
 * scope; one exchange rate per currency (`classroom.cost.fx.<CUR>`) is found by its prefix.
 */
import type { components } from "@school/api-client";
import { specOf as numericSpecOf } from "./billing-settings";

type Definition = components["schemas"]["SettingDefinitionResponse"];
type ScopeType = components["schemas"]["ScopeRef"]["type"];

export type MarketSpec =
  | { kind: "integer"; min?: number; max?: number }
  | { kind: "integerList"; min?: number; max?: number; minItems?: number; maxItems?: number }
  | { kind: "decimal"; min?: number; max?: number; nullable: boolean }
  | { kind: "boolean" }
  | { kind: "choice"; options: string[] }
  | { kind: "code"; pattern?: string };

export type GroupId = "commission" | "listing" | "money" | "lessons" | "switches";

/** The prefix of the exchange rates, one definition per currency. */
export const FX_PREFIX = "classroom.cost.fx.";

/** The sections and their keys, in the order shown. A key the API does not define is left out. */
export const MARKETPLACE_GROUPS: readonly { id: GroupId; keys: readonly string[]; prefix?: string }[] = [
  {
    id: "commission",
    keys: [
      "tutoring.commission_enabled",
      "tutoring.commission_bps",
      "classroom.cost.video_per_minute_micro_usd",
      "classroom.cost.audio_per_minute_micro_usd",
      "classroom.cost.safety_factor_pct",
      "classroom.cost.currency",
      "classroom.cost.included_minutes_video",
      "classroom.cost.included_minutes_audio",
    ],
    prefix: FX_PREFIX,
  },
  {
    id: "listing",
    keys: [
      "tutor_listing.mode",
      "tutor_listing.trial_days",
      "tutor_listing.grace_days",
      "tutor_listing.renewal_reminder_days",
      "tutor_listing.grace_reminder_days",
      "tutor_listing.invoice_valid_days",
    ],
  },
  {
    id: "money",
    keys: [
      "tutoring.payout_min_minor",
      "tutoring.payout_second_approval_minor",
      "tutoring.refund_second_approval_minor",
      "tutoring.earnings_hold_days",
      "tutoring.settlement_wait_hours",
      "tutoring.processing_cost_bps",
    ],
  },
  {
    id: "lessons",
    keys: [
      "tutoring.cancel_free_hours",
      "tutoring.min_tutor_presence_pct",
      "tutoring.durations",
      "tutoring.hold_minutes",
      "tutoring.holds_per_hour",
      "tutoring.max_live_holds",
      "tutoring.group_max_learners",
      "tutoring.group_max_sessions",
    ],
  },
  {
    id: "switches",
    keys: ["tutoring.enabled", "tutoring.payments_enabled", "tutoring.home_enabled", "tutoring.group_classes_enabled", "tutoring.reviews_enabled"],
  },
];

function record(value: unknown): Record<string, unknown> | null {
  return typeof value === "object" && value !== null && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}
const num = (value: unknown) => (typeof value === "number" ? value : undefined);

/** The editor of a definition, or null when this screen has none for it (it stays on the generic settings page). */
export function marketSpecOf(valueSchema: unknown): MarketSpec | null {
  const schema = record(valueSchema);
  if (!schema) return null;
  const numeric = numericSpecOf(schema);
  if (numeric) return numeric;
  const type = schema.type;
  const types = Array.isArray(type) ? type : [type];
  if (types.length === 1 && types[0] === "boolean") return { kind: "boolean" };
  if (Array.isArray(schema.enum) && schema.enum.length > 0 && schema.enum.every((o) => typeof o === "string")) {
    return { kind: "choice", options: schema.enum as string[] };
  }
  if (types.length === 1 && types[0] === "string") return { kind: "code", pattern: typeof schema.pattern === "string" ? schema.pattern : undefined };
  if (types.includes("number") && types.every((t) => t === "number" || t === "null")) {
    return { kind: "decimal", min: num(schema.minimum), max: num(schema.maximum), nullable: types.includes("null") };
  }
  return null;
}

export interface SettingRow {
  definition: Definition;
  spec: MarketSpec;
}

export interface SettingGroup {
  id: GroupId;
  rows: SettingRow[];
}

/**
 * The sections with the definitions the API has for this scope, each with its editor. The fixed keys keep their order; the exchange
 * rates follow, ordered by currency. A section with nothing left is still returned (empty), so the screen can say why.
 */
export function groupSettings(definitions: readonly Definition[], scope: ScopeType): SettingGroup[] {
  const byKey = new Map(definitions.map((d) => [d.key, d]));
  const usable = (definition: Definition | undefined): SettingRow | null => {
    if (!definition || !definition.allowedScopes.includes(scope)) return null;
    const spec = marketSpecOf(definition.valueSchema);
    return spec ? { definition, spec } : null;
  };
  return MARKETPLACE_GROUPS.map((group) => {
    const rows = group.keys.map((key) => usable(byKey.get(key))).filter((row): row is SettingRow => row !== null);
    if (group.prefix) {
      const prefix = group.prefix;
      const extra = definitions
        .filter((d) => d.key.startsWith(prefix))
        .sort((a, b) => a.key.localeCompare(b.key))
        .map((d) => usable(d))
        .filter((row): row is SettingRow => row !== null);
      rows.push(...extra);
    }
    return { id: group.id, rows };
  });
}

/** The currency of an exchange-rate key ("ETB" of `classroom.cost.fx.ETB`), or null for another key. */
export function fxCurrencyOf(key: string): string | null {
  return key.startsWith(FX_PREFIX) ? key.slice(FX_PREFIX.length) : null;
}

/** The catalog name of a fixed key (`tutoring.commission_bps` → `tutoring__commission_bps`). */
export const nameKeyOf = (key: string) => key.replace(/\./g, "__");

/** The value a scope works with: its own, else (at country scope) the platform's, else the definition's default. */
export function effectiveValue(
  key: string,
  own: ReadonlyMap<string, unknown>,
  inherited: ReadonlyMap<string, unknown>,
  defaultValue: unknown,
): { value: unknown; from: "OWN" | "PLATFORM" | "DEFAULT" } {
  if (own.has(key)) return { value: own.get(key), from: "OWN" };
  if (inherited.has(key)) return { value: inherited.get(key), from: "PLATFORM" };
  return { value: defaultValue, from: "DEFAULT" };
}

/** The text of a stored value in the editor ("" for an empty rate). */
export function valueToText(spec: MarketSpec, value: unknown): string {
  switch (spec.kind) {
    case "integer":
    case "decimal":
      return typeof value === "number" ? String(value) : "";
    case "integerList":
      return Array.isArray(value) ? value.join(", ") : "";
    case "boolean":
      return value === true ? "true" : value === false ? "false" : "";
    case "choice":
    case "code":
      return typeof value === "string" ? value : "";
  }
}

export type SettingProblem = "notNumber" | "range" | "count" | "duplicate" | "choice" | "pattern" | "required";
export type ParsedSetting = { ok: true; value: unknown } | { ok: false; problem: SettingProblem };

const WHOLE = /^-?\d+$/;
const DECIMAL = /^-?\d+(\.\d+)?$/;

function inRange(spec: { min?: number; max?: number }, n: number) {
  return (spec.min === undefined || n >= spec.min) && (spec.max === undefined || n <= spec.max);
}

/** The value for typed (or chosen) text, or what is wrong with it. */
export function parseSettingText(spec: MarketSpec, text: string): ParsedSetting {
  const trimmed = text.trim();
  switch (spec.kind) {
    case "integer": {
      if (!WHOLE.test(trimmed)) return { ok: false, problem: "notNumber" };
      const n = Number(trimmed);
      if (!Number.isSafeInteger(n)) return { ok: false, problem: "notNumber" };
      return inRange(spec, n) ? { ok: true, value: n } : { ok: false, problem: "range" };
    }
    case "integerList": {
      const parts = trimmed.split(/[\s,;]+/).filter((p) => p !== "");
      if (!parts.every((p) => WHOLE.test(p))) return { ok: false, problem: "notNumber" };
      const values = parts.map(Number);
      if (!values.every((n) => Number.isSafeInteger(n))) return { ok: false, problem: "notNumber" };
      if (!values.every((n) => inRange(spec, n))) return { ok: false, problem: "range" };
      if ((spec.minItems !== undefined && values.length < spec.minItems) || (spec.maxItems !== undefined && values.length > spec.maxItems)) {
        return { ok: false, problem: "count" };
      }
      if (new Set(values).size !== values.length) return { ok: false, problem: "duplicate" };
      return { ok: true, value: values };
    }
    case "decimal": {
      if (trimmed === "") return spec.nullable ? { ok: true, value: null } : { ok: false, problem: "required" };
      if (!DECIMAL.test(trimmed)) return { ok: false, problem: "notNumber" };
      const n = Number(trimmed);
      if (!Number.isFinite(n)) return { ok: false, problem: "notNumber" };
      return inRange(spec, n) ? { ok: true, value: n } : { ok: false, problem: "range" };
    }
    case "boolean":
      return trimmed === "true" ? { ok: true, value: true } : trimmed === "false" ? { ok: true, value: false } : { ok: false, problem: "choice" };
    case "choice":
      return spec.options.includes(trimmed) ? { ok: true, value: trimmed } : { ok: false, problem: "choice" };
    case "code": {
      if (trimmed === "") return { ok: false, problem: "required" };
      const value = trimmed.toUpperCase();
      if (spec.pattern) {
        let re: RegExp | null = null;
        try {
          re = new RegExp(spec.pattern);
        } catch {
          re = null;
        }
        if (re && !re.test(value)) return { ok: false, problem: "pattern" };
      }
      return { ok: true, value };
    }
  }
}

/** True when the text means a different value than the stored one (so Save is offered only then). */
export function isChanged(spec: MarketSpec, text: string, stored: unknown): boolean {
  const parsed = parseSettingText(spec, text);
  if (!parsed.ok) return text.trim() !== valueToText(spec, stored);
  return JSON.stringify(parsed.value) !== JSON.stringify(stored ?? null);
}

/** The lesson lengths a price-floor sample can use: the effective `tutoring.durations`, whole positive minutes, ascending. */
export function durationsOf(value: unknown): number[] {
  if (!Array.isArray(value)) return [];
  return [...new Set(value.filter((n): n is number => typeof n === "number" && Number.isSafeInteger(n) && n > 0))].sort((a, b) => a - b);
}
