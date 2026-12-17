/**
 * A school's plan with the platform (M31): what it has, what a year of each plan costs it for its size, the trial, the yearly
 * invoice and paying it. Every number is the API's: the student count, the prices, the discounts, the dates, the amounts and
 * the currency come from the server (the platform sets prices as data per country), and this file does no price or date
 * arithmetic. It only decides which sentence and which button the API's answer calls for. Invoices and amounts live in TanStack
 * memory for a few minutes (`SCHOOL_BILLING_GC_MS`), never in storage, an address (ids only), a title, a toast or a log.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type BillingView = S["SchoolBillingView"];
export type PlanQuote = S["SchoolPlanQuote"];
export type PlanQuotes = S["SchoolPlanQuotes"];
export type PlatformInvoice = S["PlatformInvoice"];
export type PlanState = BillingView["state"];
export type Block = NonNullable<BillingView["blocked"]>;

export const PLAN_STATES: readonly PlanState[] = ["NONE", "MANUAL", "TRIALING", "ACTIVE", "GRACE", "EXPIRED"];
export const BLOCKS: readonly Block[] = ["MANAGED_BY_PLATFORM", "PAID_AHEAD", "NO_PRICE"];
export const PRICING_MODES = ["FLAT", "BAND", "PER_STUDENT"] as const;
export type PricingMode = (typeof PRICING_MODES)[number];

/** How long the school's plan, quotes and invoices stay in memory after the page is left. */
export const SCHOOL_BILLING_GC_MS = 3 * 60_000;
export const INVOICE_PAGE = 20;

/** Query keys: ids only. */
export const sbk = {
  root: (schoolId: string) => ["school-billing", schoolId] as const,
  view: (schoolId: string) => ["school-billing", schoolId, "view"] as const,
  quotes: (schoolId: string) => ["school-billing", schoolId, "quotes"] as const,
  invoices: (schoolId: string) => ["school-billing", schoolId, "invoices"] as const,
  invoice: (schoolId: string, invoiceId: string) => ["school-billing", schoolId, "invoice", invoiceId] as const,
  availability: (schoolId: string) => ["school-billing", schoolId, "availability"] as const,
};

const api = () => getBrowserApi();

export const fetchBilling = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/billing", { params: { path: { schoolId } } }));

export const fetchQuotes = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/billing/quotes", { params: { path: { schoolId } } }));

export const startTrial = async (schoolId: string, planCode: string) =>
  unwrap(await api().POST("/api/v1/schools/{schoolId}/billing/trial", { params: { path: { schoolId } }, body: { planCode } }));

/** The invoice of the next year (201), or the one already open for the plan (200). Only the plan is sent: the price is the server's. */
export const issueInvoice = async (schoolId: string, planCode: string, idempotencyKey: string) =>
  unwrap(
    await api().POST("/api/v1/schools/{schoolId}/billing/invoices", {
      params: { path: { schoolId } },
      headers: { "Idempotency-Key": idempotencyKey },
      body: { planCode },
    }),
  );

export async function fetchInvoices(schoolId: string, cursor?: string) {
  return unwrap(
    await api().GET("/api/v1/schools/{schoolId}/billing/invoices", { params: { path: { schoolId }, query: { cursor, limit: INVOICE_PAGE } } }),
  );
}

export async function fetchInvoice(schoolId: string, invoiceId: string) {
  return unwrap(await api().GET("/api/v1/schools/{schoolId}/billing/invoices/{invoiceId}", { params: { path: { schoolId, invoiceId } } }));
}

/** True when the API says school billing is switched off for the school (the menu and the page hide it then). */
export function isBillingOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === "school_billing.disabled";
}

// --- what the answer says -----------------------------------------------------------------------------------------------------

/** A state this app does not know is treated as "no plan", never as a paid one. */
export function stateOf(view: Pick<BillingView, "state">): PlanState {
  return PLAN_STATES.includes(view.state) ? view.state : "NONE";
}

export function blockOf(view: Pick<BillingView, "blocked">): Block | null {
  return BLOCKS.includes(view.blocked as Block) ? (view.blocked as Block) : null;
}

export function modeOf(code: string | undefined): PricingMode | null {
  return PRICING_MODES.includes(code as PricingMode) ? (code as PricingMode) : null;
}

/** The date that matters in the state, as the API sent it: the end of the trial or the paid year, or of the grace. */
export function endOf(view: BillingView): string | undefined {
  switch (stateOf(view)) {
    case "TRIALING":
      return view.trialEndsAt ?? view.periodEnd;
    case "ACTIVE":
    case "MANUAL":
      return view.periodEnd;
    case "GRACE":
      return view.graceEndsAt;
    default:
      return undefined;
  }
}

export type InvoiceKind = "open" | "paid" | "expired" | "void";

/** ISSUED and OVERDUE wait for a payment, PAID is the receipt, a VOID one is closed. */
export function invoiceKind(invoice: Pick<PlatformInvoice, "status" | "voidReasonCode">): InvoiceKind {
  if (invoice.status === "PAID") return "paid";
  if (invoice.status === "ISSUED" || invoice.status === "OVERDUE") return "open";
  return invoice.voidReasonCode === "EXPIRED" ? "expired" : "void";
}

/** Whether a plan can be chosen now: the API priced it, it fits the size and there is something to pay. */
export function canChoose(quote: PlanQuote, view: BillingView): boolean {
  return view.canIssueInvoice === true && quote.fits === true && (quote.amountMinor ?? 0) > 0;
}

/** The trial is offered for a plan only when the API says the school may still have one and the plan fits. */
export function canTry(quote: PlanQuote, view: BillingView): boolean {
  return view.trialAvailable === true && quote.fits === true && stateOf(view) === "NONE";
}

/** A discount in basis points as a percentage the person reads ("15", "12.5"); the API's number, no rounding beyond it. */
export function percentOf(basisPoints: number): string {
  const whole = Math.trunc(basisPoints / 100);
  const rest = basisPoints % 100;
  if (rest === 0) return String(whole);
  return `${whole}.${String(rest).padStart(2, "0").replace(/0$/, "")}`;
}

/** The band or tier of a price line: "0–100", "501+". */
export function rangeOf(line: { minStudents?: number; maxStudents?: number | null }): string {
  const min = line.minStudents ?? 0;
  return line.maxStudents === undefined || line.maxStudents === null ? `${min}+` : `${min}–${line.maxStudents}`;
}

/** The page of the workspace (only the slug is in the address). */
export function billingPath(slug: string): string {
  return `/s/${slug}/billing`;
}
