/**
 * The platform console's tutor billing screens (M27c): the tutor plan and its prices per country, the numeric settings of the
 * listing and the directory, and the platform's invoices. Pure helpers and the API calls; the screens are `components/console/billing-*`.
 *
 * Prices, trial, grace, reminders and limits are the API's data (`plan_prices`, `tutor_listing.*`, `tutor_directory.*`): nothing here
 * names an amount, a currency, a country or a number of days. Amounts are whole minor units; the decimals of a currency come from the
 * API's reference data (`CountryResponse.currency.minorUnits`). Invoices, prices and references never go into a URL, storage, a log
 * or the page title (ids only): `components/console/billing-privacy.test.ts` checks it.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { currencyDigits, parseMoney } from "@/lib/fees/money";
import { localToInstant } from "@/lib/feed/schedule";
import { knownOr } from "@/lib/tutors/view";

type S = components["schemas"];

export type BillingPlan = S["PlanSummary"];
export type PlanPrice = S["PlanPrice"];
export type PlatformInvoice = S["PlatformInvoice"];
export type PriceKind = PlanPrice["kind"];
export type PriceState = PlanPrice["state"];
export type VoidReason = S["VoidPlatformInvoiceRequest"]["reasonCode"];

/** How long lists of prices and invoices stay in memory after the screen is left (one minute). */
export const BILLING_GC_MS = 60_000;
/** The page size of the invoice list ("Load more"). */
export const INVOICE_PAGE = 20;

/** The audience code of the plans this console edits (the API's `PlanSummary.audience`). */
export const TUTOR_AUDIENCE = "TUTOR";
export const BILLING_PERIODS = ["MONTHLY", "YEARLY"] as const;
export const INVOICE_STATUSES = ["ISSUED", "PAID", "OVERDUE", "VOID"] as const;
export const VOID_REASONS = ["REFUNDED", "MISTAKE", "FRAUD", "OTHER"] as const satisfies readonly VoidReason[];
/** Every billing period a plan can have (the API's own list), for the words of an invoice. */
export const PERIOD_CODES = ["MONTHLY", "TERMLY", "YEARLY"] as const;
/** Why an invoice is void: an administrator's reason, or the system's `EXPIRED` (nobody paid in time). */
export const VOID_REASON_CODES = [...VOID_REASONS, "EXPIRED"] as const;

/** An invoice status the catalog has words for (the API's closed list; anything else reads as open). */
export const invoiceStatusCode = (status: string) => knownOr(status, INVOICE_STATUSES, "ISSUED");
export const periodCode = (period: string) => knownOr(period, PERIOD_CODES, "MONTHLY");
/** The void reason with words, or null for a code this app does not know (its own code is shown instead). */
export const voidReasonCode = (code: string) => knownOr<(typeof VOID_REASON_CODES)[number] | "">(code, VOID_REASON_CODES, "") || null;

export interface InvoiceFilters {
  status?: (typeof INVOICE_STATUSES)[number];
  countryCode?: string;
  /** The tutor's id (a UUID), never a name. */
  subscriberId?: string;
}

export const bk = {
  plans: ["billing", "plans"] as const,
  prices: (planCode: string) => ["billing", "prices", planCode] as const,
  pricesAll: ["billing", "prices"] as const,
  invoices: (filters: InvoiceFilters) => ["billing", "invoices", filters] as const,
  invoicesAll: ["billing", "invoices"] as const,
  invoice: (id: string) => ["billing", "invoice", id] as const,
};

const api = () => getBrowserApi();

export const fetchBillingPlans = async () => unwrap(await api().GET("/api/v1/platform/billing/plans"));

export async function updateBillingPlan(planCode: string, body: S["PlanUpdateRequest"]) {
  return unwrap(await api().PATCH("/api/v1/platform/billing/plans/{planCode}", { params: { path: { planCode } }, body }));
}

export async function fetchPlanPrices(planCode: string) {
  return unwrap(await api().GET("/api/v1/platform/billing/plans/{planCode}/prices", { params: { path: { planCode } } }));
}

export async function createPlanPrice(planCode: string, body: S["CreatePlanPriceRequest"], idempotencyKey: string) {
  return unwrap(
    await api().POST("/api/v1/platform/billing/plans/{planCode}/prices", {
      params: { path: { planCode } },
      body,
      headers: { "Idempotency-Key": idempotencyKey },
    }),
  );
}

export async function retirePlanPrice(planCode: string, priceId: string, effectiveAt?: string) {
  return unwrap(
    await api().POST("/api/v1/platform/billing/plans/{planCode}/prices/{priceId}/retire", {
      params: { path: { planCode, priceId } },
      body: effectiveAt ? { effectiveAt } : {},
    }),
  );
}

export async function fetchInvoices(filters: InvoiceFilters, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/billing/invoices", { params: { query: { ...filters, cursor, limit: INVOICE_PAGE } } }));
}

export async function fetchInvoice(invoiceId: string) {
  return unwrap(await api().GET("/api/v1/platform/billing/invoices/{invoiceId}", { params: { path: { invoiceId } } }));
}

export async function voidInvoice(invoiceId: string, reasonCode: VoidReason) {
  return unwrap(
    await api().POST("/api/v1/platform/billing/invoices/{invoiceId}/void", { params: { path: { invoiceId } }, body: { reasonCode } }),
  );
}

// --- money -----------------------------------------------------------------------------------------------------------

/** What the screens know about the currencies: the decimals each country's currency has, from the API's reference data. */
export type CurrencyDigits = ReadonlyMap<string, number>;

export function currencyDigitsOf(countries: readonly S["CountryResponse"][]): CurrencyDigits {
  return new Map(countries.map((c) => [c.currency.code, c.currency.minorUnits]));
}

/** The decimals of `currency`: the reference data's, else the code's own (`Intl`). */
export function digitsFor(digits: CurrencyDigits, currency: string): number {
  return digits.get(currency) ?? currencyDigits(currency);
}

// --- the price form ----------------------------------------------------------------------------------------------------

export type PriceFormProblem =
  | "amountInvalid"
  | "amountZero"
  | "effectiveInvalid"
  | "effectivePast"
  | "untilRequired"
  | "untilInvalid"
  | "untilBeforeStart";

export interface PriceFormInput {
  kind: PriceKind;
  countryCode: string;
  currencyCode: string;
  /** The amount as typed. */
  amount: string;
  /** "yyyy-MM-ddTHH:mm" on the wall clock of the display zone; blank means now. */
  effectiveFrom: string;
  effectiveUntil: string;
}

export type PriceFormResult =
  | { ok: true; body: S["CreatePlanPriceRequest"] }
  | { ok: false; problems: Partial<Record<"amount" | "effectiveFrom" | "effectiveUntil", PriceFormProblem>> };

/**
 * The request for a typed price form, or what is wrong with it. The amount becomes whole minor units with `digits` decimals
 * (no float arithmetic); the dates are wall-clock times of `timeZone` (the display place's, never the browser's) turned into
 * instants. A start in the past is refused here as the API does; everything else (ranges, order against other prices, overlaps) is
 * the API's to decide and its sentence is shown.
 */
export function buildPriceRequest(input: PriceFormInput, digits: number, timeZone: string, now: Date): PriceFormResult {
  const problems: Extract<PriceFormResult, { ok: false }>["problems"] = {};
  const minor = parseMoney(input.amount, input.currencyCode, digits);
  if (minor === null) problems.amount = "amountInvalid";
  else if (minor === 0) problems.amount = "amountZero";

  let from: Date | null = null;
  if (input.effectiveFrom.trim() !== "") {
    from = localToInstant(input.effectiveFrom, timeZone);
    if (!from) problems.effectiveFrom = "effectiveInvalid";
    else if (from.getTime() < now.getTime() - 60_000) problems.effectiveFrom = "effectivePast";
  }
  let until: Date | null = null;
  if (input.kind === "PROMOTION") {
    if (input.effectiveUntil.trim() === "") problems.effectiveUntil = "untilRequired";
    else {
      until = localToInstant(input.effectiveUntil, timeZone);
      if (!until) problems.effectiveUntil = "untilInvalid";
      else if (until.getTime() <= (from ?? now).getTime()) problems.effectiveUntil = "untilBeforeStart";
    }
  }
  if (Object.keys(problems).length > 0 || minor === null) return { ok: false, problems };
  return {
    ok: true,
    body: {
      countryCode: input.countryCode,
      currencyCode: input.currencyCode,
      amountMinor: minor,
      kind: input.kind,
      ...(from ? { effectiveFrom: from.toISOString() } : {}),
      ...(until ? { effectiveUntil: until.toISOString() } : {}),
    },
  };
}

/** The retirement instant for a typed local time (blank = now: the API's default), or what is wrong with it. */
export function retireInstant(
  local: string,
  timeZone: string,
  now: Date,
): { ok: true; at?: string } | { ok: false; problem: "effectiveInvalid" | "effectivePast" } {
  if (local.trim() === "") return { ok: true };
  const at = localToInstant(local, timeZone);
  if (!at) return { ok: false, problem: "effectiveInvalid" };
  if (at.getTime() < now.getTime() - 60_000) return { ok: false, problem: "effectivePast" };
  return { ok: true, at: at.toISOString() };
}

// --- the prices of one country -----------------------------------------------------------------------------------------

export interface CountryPrices {
  countryCode: string;
  /** The standard price in force now, if any. */
  standard?: PlanPrice;
  /** A promotion in force now, if any (it lowers what a tutor pays; the standard price stays the list price). */
  promotion?: PlanPrice;
  /** Prices that start later (standard or promotion), the soonest first. */
  scheduled: PlanPrice[];
  /** Everything else, newest first: superseded, ended and retired versions. Nothing is deleted. */
  history: PlanPrice[];
  /** True when tutors in this country can subscribe: a standard price is in force. */
  canSubscribe: boolean;
}

const byStart = (a: PlanPrice, b: PlanPrice) => Date.parse(a.effectiveFrom) - Date.parse(b.effectiveFrom);

/** A price withdrawn at or before its own start never takes effect (the API cannot retire a price before it starts, so that is how one is cancelled). */
function neverStarts(price: PlanPrice): boolean {
  return price.retiredAt !== undefined && price.retiredAt !== null && Date.parse(price.retiredAt) <= Date.parse(price.effectiveFrom);
}

/** The state to show for a version: the API's, except that a price that will never start is shown as retired. */
export function displayState(price: PlanPrice): PriceState {
  return price.state === "SCHEDULED" && neverStarts(price) ? "RETIRED" : price.state;
}

/** The API's versions of a plan's prices grouped per country: those of `countryCodes` in that order, then any other country that has prices. */
export function groupPrices(prices: readonly PlanPrice[], countryCodes: readonly string[]): CountryPrices[] {
  const codes = [...countryCodes];
  for (const p of prices) if (!codes.includes(p.countryCode)) codes.push(p.countryCode);
  return codes.map((countryCode) => {
    const own = prices.filter((p) => p.countryCode === countryCode);
    const standard = own.find((p) => p.state === "CURRENT" && p.kind === "STANDARD");
    const promotion = own.find((p) => p.state === "CURRENT" && p.kind === "PROMOTION");
    return {
      countryCode,
      standard,
      promotion,
      scheduled: own.filter((p) => p.state === "SCHEDULED" && !neverStarts(p)).sort(byStart),
      history: own.filter((p) => p.state === "SUPERSEDED" || p.state === "EXPIRED" || p.state === "RETIRED" || neverStarts(p)).sort((a, b) => byStart(b, a)),
      canSubscribe: standard !== undefined,
    };
  });
}

/** A price version can still be retired: it is in force or waiting to start, and no retirement is set yet. */
export function canRetire(price: PlanPrice): boolean {
  return (price.state === "CURRENT" || price.state === "SCHEDULED") && !price.retiredAt;
}

/** The plans this console edits: the tutor audience's. */
export function tutorPlans(plans: readonly BillingPlan[]): BillingPlan[] {
  return plans.filter((p) => p.audience === TUTOR_AUDIENCE);
}

// --- invoices ----------------------------------------------------------------------------------------------------------

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** A tutor id typed into the filter: a UUID (lower-cased), or null. Nothing else (a name, a phone number) is accepted. */
export function parseTutorId(text: string): string | null {
  const value = text.trim();
  return UUID.test(value) ? value.toLowerCase() : null;
}

/** An invoice can be voided (an open one cancelled, a paid one reversed) unless it already is void. */
export function canVoid(invoice: Pick<PlatformInvoice, "status">): boolean {
  return invoice.status !== "VOID";
}

/** A paid invoice's void is a reversal: the period it bought is taken back and the money is returned outside the system. */
export function isReversal(invoice: Pick<PlatformInvoice, "status">): boolean {
  return invoice.status === "PAID";
}

/** The status's tone for its badge. */
export function invoiceTone(status: string): "good" | "bad" | "neutral" {
  return status === "PAID" ? "good" : status === "VOID" || status === "OVERDUE" ? "bad" : "neutral";
}

/** The invoice filters as the API takes them: only what is set. */
export function cleanFilters(filters: InvoiceFilters): InvoiceFilters {
  const out: InvoiceFilters = {};
  if (filters.status) out.status = filters.status;
  if (filters.countryCode) out.countryCode = filters.countryCode;
  if (filters.subscriberId) out.subscriberId = filters.subscriberId;
  return out;
}
