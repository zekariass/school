/**
 * The platform console's school billing screens (M31): the prices of the school plans by size (bands or per student with volume
 * tiers) and the per-school discounts. Pure helpers and the API calls; the screens are `components/console/billing-school-*`.
 *
 * Prices and discounts are the API's data: nothing here names an amount, a currency, a country or a size. Amounts are whole minor
 * units typed through `parseMoney` with the currency's decimals; percentages are typed as percent and sent as basis points
 * (integers, no float arithmetic on money). Nothing goes into a URL, storage, a log or the page title.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { parseMoney } from "@/lib/fees/money";
import { localToInstant } from "@/lib/feed/schedule";

type S = components["schemas"];

export type BillingPlan = S["PlanSummary"];
export type PlanPriceTier = S["PlanPriceTier"];
export type SchoolDiscount = S["SchoolDiscount"];
export type DiscountReason = S["CreateSchoolDiscountRequest"]["reasonCode"];

export const SCHOOL_AUDIENCE = "SCHOOL";
export const SCHOOL_PRICING_MODES = ["BAND", "PER_STUDENT", "FLAT"] as const;
export type SchoolPricingMode = (typeof SCHOOL_PRICING_MODES)[number];
export const DISCOUNT_REASONS = ["PILOT", "PARTNERSHIP", "NON_PROFIT", "HARDSHIP", "LOYALTY", "OTHER"] as const satisfies readonly DiscountReason[];
export const MAX_TIERS = 20;
export const NOTE_MAX = 500;

export const sbkc = {
  discounts: ["billing", "school-discounts"] as const,
  schoolDiscounts: (schoolId: string) => ["billing", "school-discounts", schoolId] as const,
};

const api = () => getBrowserApi();

/** The school plans that are sold by the year (a plan without a billing period, like the free one, has no price to set). */
export function schoolPlans(plans: readonly BillingPlan[]): BillingPlan[] {
  return plans.filter((p) => p.audience === SCHOOL_AUDIENCE && !!p.billingPeriod);
}

export async function fetchCurrentDiscounts(cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/billing/school-discounts", { params: { query: { cursor, limit: 50 } } }));
}

export async function fetchSchoolDiscounts(schoolId: string) {
  return unwrap(await api().GET("/api/v1/platform/billing/schools/{schoolId}/discounts", { params: { path: { schoolId } } }));
}

export async function createSchoolDiscount(schoolId: string, body: S["CreateSchoolDiscountRequest"], idempotencyKey: string) {
  return unwrap(
    await api().POST("/api/v1/platform/billing/schools/{schoolId}/discounts", {
      params: { path: { schoolId } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );
}

export async function revokeSchoolDiscount(schoolId: string, discountId: string) {
  return unwrap(await api().POST("/api/v1/platform/billing/schools/{schoolId}/discounts/{discountId}/revoke", { params: { path: { schoolId, discountId } } }));
}

// --- percentages ---------------------------------------------------------------------------------------------------------

/**
 * A percentage as typed ("15", "12.5", "12,5") in basis points (1500, 1250), or null when it is not a number from 0 to 100 with at
 * most two decimals. Parsed from the digits, never with floating point.
 */
export function parsePercent(text: string): number | null {
  const cleaned = text.trim().replace(",", ".");
  const match = /^(\d{1,3})(?:\.(\d{1,2}))?$/.exec(cleaned);
  if (!match) return null;
  const bp = Number(match[1]) * 100 + Number((match[2] ?? "").padEnd(2, "0"));
  return bp <= 10_000 ? bp : null;
}

/** Basis points as the percentage a person reads and edits ("15", "12.5"). */
export function percentText(bp: number): string {
  const whole = Math.trunc(bp / 100);
  const rest = bp % 100;
  return rest === 0 ? String(whole) : `${whole}.${String(rest).padStart(2, "0").replace(/0$/, "")}`;
}

// --- tiers -----------------------------------------------------------------------------------------------------------------

/** One row of the tier form: where it starts is computed (0, then the end of the row above plus one); the last row has no end. */
export interface TierRow {
  /** The last student count of the row as typed; blank on the last row. */
  max: string;
  /** BAND: the band's yearly price as typed. */
  amount: string;
  /** The discount in percent as typed (blank = none). */
  discount: string;
}

export type TierProblem = "empty" | "tooMany" | "maxInvalid" | "maxNotAfter" | "amountInvalid" | "discountInvalid";

/** Where each row starts, from the ends typed above it (null once an end above is not a number). */
export function tierStarts(rows: readonly TierRow[]): (number | null)[] {
  const starts: (number | null)[] = [];
  let next: number | null = 0;
  for (const row of rows) {
    starts.push(next);
    const max = /^\d+$/.test(row.max.trim()) ? Number(row.max.trim()) : null;
    next = next !== null && max !== null ? max + 1 : null;
  }
  return starts;
}

/**
 * The tiers of a request, or the first problem: 1 to 20 rows, every row but the last with an end after its start, the last open;
 * BAND rows need an amount (at least one above zero is the API's rule), PER_STUDENT rows have none; discounts 0 to 100 %.
 */
export function buildTiers(mode: SchoolPricingMode, rows: readonly TierRow[], currency: string, digits: number): { tiers: PlanPriceTier[] } | { problem: TierProblem; row: number } {
  if (mode === "FLAT") return { tiers: [] };
  if (rows.length === 0) return { problem: "empty", row: 0 };
  if (rows.length > MAX_TIERS) return { problem: "tooMany", row: MAX_TIERS };
  const starts = tierStarts(rows);
  const tiers: PlanPriceTier[] = [];
  for (let i = 0; i < rows.length; i++) {
    const row = rows[i]!;
    const last = i === rows.length - 1;
    const start = starts[i];
    let max: number | undefined;
    if (!last) {
      if (!/^\d+$/.test(row.max.trim())) return { problem: "maxInvalid", row: i };
      max = Number(row.max.trim());
      if (start === null || start === undefined || max < start) return { problem: "maxNotAfter", row: i };
    }
    const discount = row.discount.trim() === "" ? 0 : parsePercent(row.discount);
    if (discount === null) return { problem: "discountInvalid", row: i };
    let amountMinor: number | undefined;
    if (mode === "BAND") {
      const parsed = parseMoney(row.amount, currency, digits);
      if (parsed === null) return { problem: "amountInvalid", row: i };
      amountMinor = parsed;
    }
    tiers.push({ minStudents: start ?? 0, ...(max !== undefined ? { maxStudents: max } : {}), ...(amountMinor !== undefined ? { amountMinor } : {}), discountBasisPoints: discount });
  }
  return { tiers };
}

/** A tier's range as people read it: "0–100", "501+". */
export function tierRange(t: { minStudents: number; maxStudents?: number | null }): string {
  return t.maxStudents === undefined || t.maxStudents === null ? `${t.minStudents}+` : `${t.minStudents}–${t.maxStudents}`;
}

export type StartProblem = "effectiveInvalid" | "effectivePast";

/**
 * The start of a new price version as typed: a wall-clock time ("yyyy-MM-ddTHH:mm") of `timeZone` (the display place's, never the
 * browser's) turned into an instant; blank means now (the API's default). A start in the past is refused here as the API does;
 * whether it fits the versions around it is the API's to decide.
 */
export function scheduleStart(local: string, timeZone: string, now: Date): { ok: true; effectiveFrom?: string } | { ok: false; problem: StartProblem } {
  if (local.trim() === "") return { ok: true };
  const at = localToInstant(local, timeZone);
  if (!at) return { ok: false, problem: "effectiveInvalid" };
  if (at.getTime() < now.getTime() - 60_000) return { ok: false, problem: "effectivePast" };
  return { ok: true, effectiveFrom: at.toISOString() };
}

/** A UUID as typed (a school's id: never a name). */
export function parseSchoolId(text: string): string | null {
  const v = text.trim().toLowerCase();
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(v) ? v : null;
}
