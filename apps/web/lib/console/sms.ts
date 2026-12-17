/**
 * SMS delivery (platform console): provider and country routing, limits with their safe bounds, the delivery summary, alerts and the
 * test message. The pure rules (bounds, parsing, summaries) live here and are tested; the calls go through the BFF. Nothing an
 * administrator types or reads here is a code, a message text or a full number: configuration values name environment variables,
 * counts are per provider, country and status, and the test message goes to one's own number (the answer carries a masked one).
 * The API stays the authority: it refuses a value weaker than its bound whatever this file says.
 */
import type { components } from "@school/api-client";
import { unwrap, ensureOk } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";

type S = components["schemas"];

export type SmsOverview = S["SmsOverview"];
export type SmsProvider = S["SmsProviderView"];
export type SmsCountry = S["SmsCountryView"];
export type SmsLimit = S["SmsLimitView"];
export type SmsSummary = S["SmsSummary"];
export type SmsAlert = S["SmsAlertView"];
export type SmsTestResult = S["SmsTestSendResult"];
export type SmsProviderKind = SmsProvider["kind"];
export type SmsWebhookMode = SmsProvider["webhookMode"];

/** What this screen reads stays in memory for a minute after it is left, and no longer. */
export const SMS_GC_MS = 60_000;

/** The summary window: hours, as the API accepts (1 to 168). */
export const SUMMARY_HOURS = [24, 72, 168] as const;

/** Query keys carry only a window of hours. */
export const smk = {
  overview: ["sms", "overview"] as const,
  summary: (hours: number) => ["sms", "summary", hours] as const,
};

const api = () => getBrowserApi();

export const fetchSmsOverview = async (): Promise<SmsOverview> => unwrap(await api().GET("/api/v1/platform/sms/overview"));

export const fetchSmsSummary = async (hours: number): Promise<SmsSummary> =>
  unwrap(await api().GET("/api/v1/platform/sms/summary", { params: { query: { hours } } }));

export interface ProviderInput {
  kind: SmsProviderKind;
  displayName: string;
  enabled: boolean;
  config: Record<string, unknown>;
  webhookMode: SmsWebhookMode;
  webhookHeader?: string;
  webhookSecretRef?: string;
}

export const saveSmsProvider = async (id: string, input: ProviderInput): Promise<SmsProvider> =>
  unwrap(await api().PUT("/api/v1/platform/sms/providers/{id}", { params: { path: { id } }, body: input }));

export interface CountryInput {
  signinEnabled: boolean;
  providerIds: string[];
  senderId?: string;
  /** Limit key to value; null removes the country's own value. */
  limits?: Record<string, number | null>;
}

export const saveSmsCountry = async (code: string, input: CountryInput): Promise<SmsCountry> =>
  unwrap(await api().PUT("/api/v1/platform/sms/countries/{code}", { params: { path: { code } }, body: input as never }));

export const saveSmsLimits = async (values: Record<string, number>): Promise<SmsLimit[]> =>
  unwrap(await api().PUT("/api/v1/platform/sms/limits", { body: { values } }));

export const saveSmsDenyPrefixes = async (prefixes: string[]): Promise<string[]> =>
  unwrap(await api().PUT("/api/v1/platform/sms/deny-prefixes", { body: { prefixes } }));

export const acknowledgeSmsAlert = async (id: string): Promise<void> => {
  ensureOk(await api().POST("/api/v1/platform/sms/alerts/{id}/acknowledge", { params: { path: { id } } }));
};

/** No `Idempotency-Key`: a test message is meant to be sent again, and three an hour is the API's limit. */
export const sendSmsTest = async (): Promise<SmsTestResult> => unwrap(await api().POST("/api/v1/platform/sms/test-send"));

// ------------------------------------------------------------------ limits

export type LimitProblem = "empty" | "notWhole" | "tooLow" | "tooHigh";

/** Checks a typed limit against its safe bound (the API checks again). Null: acceptable. */
export function limitProblem(limit: Pick<SmsLimit, "min" | "max">, text: string): LimitProblem | null {
  const trimmed = text.trim();
  if (trimmed === "") return "empty";
  if (!/^\d{1,9}$/.test(trimmed)) return "notWhole";
  const value = Number(trimmed);
  if (value < limit.min) return "tooLow";
  if (value > limit.max) return "tooHigh";
  return null;
}

/** The limits whose typed text differs from the stored value (and are valid): what a Save sends. */
export function changedLimits(limits: readonly SmsLimit[], drafts: Readonly<Record<string, string>>): Record<string, number> {
  const out: Record<string, number> = {};
  for (const limit of limits) {
    const draft = drafts[limit.key];
    if (draft === undefined || limitProblem(limit, draft) !== null) continue;
    const value = Number(draft.trim());
    if (value !== limit.value) out[limit.key] = value;
  }
  return out;
}

// ------------------------------------------------------------------ deny list

const PREFIX = /^\+[0-9]{1,8}$/;

export type DenyParse = { ok: true; prefixes: string[] } | { ok: false; problem: "invalid" | "baseline" | "tooMany" };

/** Reads one prefix per line (or separated by commas or spaces); the baseline must stay in the list. */
export function parseDenyPrefixes(text: string, baseline: readonly string[]): DenyParse {
  const items = text
    .split(/[\s,;]+/)
    .map((s) => s.trim())
    .filter((s) => s !== "");
  const unique = [...new Set(items)];
  if (unique.some((p) => !PREFIX.test(p))) return { ok: false, problem: "invalid" };
  if (unique.length > 200) return { ok: false, problem: "tooMany" };
  if (baseline.some((p) => !unique.includes(p))) return { ok: false, problem: "baseline" };
  return { ok: true, prefixes: unique };
}

// ------------------------------------------------------------------ provider configuration

export const PROVIDER_ID = /^[a-z][a-z0-9-]{1,39}$/;
export const SECRET_NAME = /^SCHOOL_SMS_SECRET_[A-Z0-9_]{1,40}$/;

export type ConfigParse = { ok: true; value: Record<string, unknown> } | { ok: false };

/** The configuration is edited as JSON text (the names of environment variables, never a credential). */
export function parseConfigText(text: string): ConfigParse {
  try {
    const value: unknown = JSON.parse(text);
    return value !== null && typeof value === "object" && !Array.isArray(value) ? { ok: true, value: value as Record<string, unknown> } : { ok: false };
  } catch {
    return { ok: false };
  }
}

/** A starting configuration for a new provider: placeholders only (the variable names are examples to replace). */
export function configTemplate(kind: SmsProviderKind): string {
  const value =
    kind === "AFRICASTALKING"
      ? { username: "", apiKeySecretRef: "SCHOOL_SMS_SECRET_AT_API_KEY", sandbox: false }
      : {
          url: "",
          method: "POST",
          headers: { Authorization: "Bearer {secret:SCHOOL_SMS_SECRET_GATEWAY_TOKEN}" },
          bodyFormat: "JSON",
          bodyTemplate: '{"to": "{to}", "text": "{text}", "from": "{sender}", "ref": "{ref}"}',
          successStatuses: [200, 202],
          successJsonPath: "$.status",
          successJsonValues: ["queued"],
          messageIdJsonPath: "$.id",
          errorCodeJsonPath: "$.error",
        };
  return JSON.stringify(value, null, 2);
}

/** The problem codes the API reports (and the screen words); anything else is shown as a generic sentence. */
export const KNOWN_PROBLEMS = [
  "config_invalid",
  "url_invalid",
  "url_not_https",
  "url_host_not_allowed",
  "url_host_internal",
  "url_host_unknown",
  "method_invalid",
  "body_format_invalid",
  "body_template_invalid",
  "body_template_not_json",
  "body_placeholder_invalid",
  "url_placeholder_invalid",
  "headers_invalid",
  "header_invalid",
  "header_placeholder_invalid",
  "header_credential_invalid",
  "credential_in_request_invalid",
  "unknown_key",
  "sandbox_not_allowed",
  "to_format_invalid",
  "successStatuses_invalid",
  "transientStatuses_invalid",
  "successJsonPath_invalid",
  "messageIdJsonPath_invalid",
  "errorCodeJsonPath_invalid",
  "successJsonValues_invalid",
  "connect_timeout_invalid",
  "read_timeout_invalid",
  "receipt_invalid",
  "username_invalid",
  "api_key_secret_ref_invalid",
  "display_name_invalid",
  "webhook_not_configured",
  "webhook_secret_ref_invalid",
  "webhook_header_invalid",
  "providers_invalid",
  "sender_id_invalid",
  "country_not_enabled",
  "no_provider",
] as const;

export type KnownProblem = (typeof KNOWN_PROBLEMS)[number];

export function isKnownProblem(code: string): code is KnownProblem {
  return (KNOWN_PROBLEMS as readonly string[]).includes(code);
}

/** The alert kinds the screen has words for (anything else is shown as a plain "Alert"). */
export const ALERT_KINDS = ["BUDGET_HOURLY", "BUDGET_DAILY", "PROVIDER_CIRCUIT_OPEN", "NO_PROVIDER", "LIMITER_UNAVAILABLE", "NOT_CONFIGURED", "DEFERRAL_STILL_SET"] as const;
export type AlertKind = (typeof ALERT_KINDS)[number];

export function alertKind(kind: string): AlertKind | "OTHER" {
  return (ALERT_KINDS as readonly string[]).includes(kind) ? (kind as AlertKind) : "OTHER";
}

/** The limits that have a name of their own in the catalog (the key with its dots as underscores). */
export const LIMIT_NAMES = [
  "sms_signin_codes_per_phone_per_hour",
  "sms_max_per_phone_per_hour",
  "sms_signin_resend_cooldown_seconds",
  "sms_signin_per_address_per_hour",
  "sms_per_prefix_per_hour",
  "sms_per_country_per_minute",
  "sms_budget_hourly",
  "sms_budget_daily",
  "sms_provider_max_attempts",
  "sms_provider_breaker_failures",
  "sms_provider_breaker_open_seconds",
  "sms_share_invite_percent",
  "sms_share_notice_percent",
  "sms_invite_per_key_per_day",
] as const;
export type LimitName = (typeof LIMIT_NAMES)[number];

export function limitName(key: string): LimitName | null {
  const name = key.replaceAll(".", "_");
  return (LIMIT_NAMES as readonly string[]).includes(name) ? (name as LimitName) : null;
}

/** "provider_not_ready:gw" to its code and the provider it is about. */
export function splitProblem(problem: string): { code: string; subject?: string } {
  const at = problem.indexOf(":");
  return at < 0 ? { code: problem } : { code: problem.slice(0, at), subject: problem.slice(at + 1) };
}

// ------------------------------------------------------------------ delivery summary

export interface ProviderTotals {
  providerId: string;
  countryCode: string;
  accepted: number;
  rejected: number;
  failed: number;
  refused: number;
  delivered: number;
  undelivered: number;
}

export interface DeliveryTotals {
  accepted: number;
  rejected: number;
  failed: number;
  refused: number;
  delivered: number;
  undelivered: number;
  /** Delivered of the messages whose receipt is final; null when no receipt has arrived. */
  deliveryRate: number | null;
  rows: ProviderTotals[];
}

/** Folds the API's counts (per provider, country, kind of row and status) into totals and one row per provider and country. */
export interface CountRow {
  providerId: string;
  countryCode: string;
  eventType?: string;
  status: string;
  count: number;
}

export function summarizeDelivery(counts: readonly CountRow[]): DeliveryTotals {
  const rows = new Map<string, ProviderTotals>();
  const total: DeliveryTotals = { accepted: 0, rejected: 0, failed: 0, refused: 0, delivered: 0, undelivered: 0, deliveryRate: null, rows: [] };
  for (const c of counts) {
    const key = `${c.providerId}|${c.countryCode}`;
    const row = rows.get(key) ?? { providerId: c.providerId, countryCode: c.countryCode, accepted: 0, rejected: 0, failed: 0, refused: 0, delivered: 0, undelivered: 0 };
    rows.set(key, row);
    switch (c.status) {
      case "ACCEPTED":
        row.accepted += c.count;
        total.accepted += c.count;
        break;
      case "REJECTED":
        row.rejected += c.count;
        total.rejected += c.count;
        break;
      case "FAILED_TRANSIENT":
      case "FAILED_PROVIDER":
        row.failed += c.count;
        total.failed += c.count;
        break;
      case "SKIPPED":
      case "THROTTLED":
        row.refused += c.count;
        total.refused += c.count;
        break;
      case "DELIVERED":
        row.delivered += c.count;
        total.delivered += c.count;
        break;
      case "UNDELIVERED":
        row.undelivered += c.count;
        total.undelivered += c.count;
        break;
      default:
        break;
    }
  }
  const final = total.delivered + total.undelivered;
  total.deliveryRate = final > 0 ? total.delivered / final : null;
  total.rows = [...rows.values()].sort((a, b) => a.providerId.localeCompare(b.providerId) || a.countryCode.localeCompare(b.countryCode));
  return total;
}

/** True when the screen should say that something needs a look: an open alert, or a country that is on but not ready. */
export function smsNeedsAttention(overview: SmsOverview, alerts: readonly SmsAlert[]): boolean {
  return alerts.length > 0 || overview.countries.some((c) => c.signinEnabled && !c.ready);
}
