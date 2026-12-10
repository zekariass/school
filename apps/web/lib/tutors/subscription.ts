/**
 * The tutor's listing subscription and the platform's invoices to the tutor (M27c). Every number here is the API's: the
 * price, the trial and grace lengths, the dates, the amounts and the currency come from the server (an administrator edits
 * them in the database), and this file does no price or date arithmetic. It only decides which sentence and which button
 * the API's answer calls for. Names, amounts, references and invoice data live in TanStack memory for a few minutes
 * (`TUTOR_GC_MS`), never in storage, an address (ids only), a title, a toast or a log.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { knownOr } from "./view";

type S = components["schemas"];

export type ListingSubscription = S["TutorListingSubscription"];
export type ListingPrice = S["TutorListingPrice"];
export type PlatformInvoice = S["PlatformInvoice"];

export type SubscriptionState = ListingSubscription["state"];
export type BlockedReason = NonNullable<ListingSubscription["blocked"]>;

export const SUBSCRIPTION_STATES: readonly SubscriptionState[] = ["NONE", "TRIALING", "ACTIVE", "GRACE", "EXPIRED"];
export const BLOCKED_REASONS: readonly BlockedReason[] = ["NOT_VERIFIED", "SUSPENDED", "LISTING_NOT_APPROVED", "NO_PRICE", "PAID_AHEAD", "LISTING_FREE"];
/** The billing periods the API names; any other code is shown without a unit rather than guessed. */
export const BILLING_PERIODS = ["MONTHLY", "HALF_YEARLY", "YEARLY"] as const;
export type BillingPeriod = (typeof BILLING_PERIODS)[number];

/** How long the tutor's subscription and invoices stay in memory after the screen is left (as the rest of the tutor area). */
export const SUBSCRIPTION_GC_MS = 3 * 60_000;
/** The page size of the invoice list ("Load more"). */
export const INVOICE_PAGE = 20;

/** Query keys: ids only, under the tutor's own `["tutors", "me"]` root, so a change of the profile also refreshes them. */
export const sk = {
  state: ["tutors", "me", "listing-subscription"] as const,
  invoices: ["tutors", "me", "listing-subscription", "invoices"] as const,
  invoice: (invoiceId: string) => ["tutors", "me", "listing-subscription", "invoice", invoiceId] as const,
};

const api = () => getBrowserApi();

export const fetchSubscription = async () => unwrap(await api().GET("/api/v1/tutors/me/listing-subscription"));

/** Starts the free trial. No request body: its length and who may start it are the server's. */
export const startTrial = async () => unwrap(await api().POST("/api/v1/tutors/me/listing-subscription/trial"));

/** The invoice for the next period (201), or the one already open (200). The price is the server's; nothing is sent. */
export const issueInvoice = async () => unwrap(await api().POST("/api/v1/tutors/me/listing-subscription/invoices"));

export async function fetchInvoices(cursor?: string) {
  return unwrap(await api().GET("/api/v1/tutors/me/listing-subscription/invoices", { params: { query: { cursor, limit: INVOICE_PAGE } } }));
}

export async function fetchInvoice(invoiceId: string) {
  return unwrap(await api().GET("/api/v1/tutors/me/listing-subscription/invoices/{invoiceId}", { params: { path: { invoiceId } } }));
}

// --- what the answer says -----------------------------------------------------------------------------------------------

/** The state the screen explains: a state this app does not know is treated as no subscription, never as a paid one. */
export function stateOf(subscription: Pick<ListingSubscription, "state">): SubscriptionState {
  return knownOr(subscription.state, SUBSCRIPTION_STATES, "NONE");
}

/** The reason the API gives for why the tutor cannot subscribe now; an unknown code is no reason (the API refuses anyway). */
export function blockedOf(subscription: Pick<ListingSubscription, "blocked">): BlockedReason | null {
  return BLOCKED_REASONS.includes(subscription.blocked as BlockedReason) ? (subscription.blocked as BlockedReason) : null;
}

/**
 * The headline sentence: one key of `tutors.subscription.headline`. A tutor who never subscribed and cannot is told why
 * (`blocked` decides); once there is a run, the state decides and a block is a second line (`noteOf`).
 */
export type Headline =
  | "NONE_TRIAL"
  | "NONE_PAY"
  | "NONE_NOT_VERIFIED"
  | "NONE_SUSPENDED"
  | "NONE_LISTING_NOT_APPROVED"
  | "NONE_IN_REVIEW"
  | "NONE_NO_PRICE"
  /** The listing is free in this country (`tutor_listing.mode` FREE): there is nothing to subscribe to. */
  | "NONE_LISTING_FREE"
  | "TRIALING"
  | "ACTIVE"
  | "GRACE"
  | "EXPIRED";

/** The profile's listing status (the API's), which tells a listing in review from one that was never sent. */
export const IN_REVIEW = "PENDING_REVIEW";

export function headlineOf(subscription: ListingSubscription, listingStatus?: string): Headline {
  const state = stateOf(subscription);
  if (state !== "NONE") return state;
  const blocked = blockedOf(subscription);
  if (blocked === "LISTING_NOT_APPROVED" && listingStatus === IN_REVIEW) return "NONE_IN_REVIEW";
  if (blocked === "NOT_VERIFIED" || blocked === "SUSPENDED" || blocked === "LISTING_NOT_APPROVED" || blocked === "NO_PRICE" || blocked === "LISTING_FREE") return `NONE_${blocked}`;
  return subscription.trialAvailable ? "NONE_TRIAL" : "NONE_PAY";
}

/** The reason that still applies after a first run (a suspension, a price withdrawn, an edit awaiting review, paid ahead). */
export function noteOf(subscription: ListingSubscription, listingStatus?: string): BlockedReason | "IN_REVIEW" | null {
  if (stateOf(subscription) === "NONE") return null;
  const blocked = blockedOf(subscription);
  return blocked === "LISTING_NOT_APPROVED" && listingStatus === IN_REVIEW ? "IN_REVIEW" : blocked;
}

/** The state's date as the API sent it (an instant): the end of the trial or paid period, or of the grace. */
export function endOf(subscription: ListingSubscription): string | undefined {
  switch (stateOf(subscription)) {
    case "TRIALING":
      return subscription.trialEndsAt ?? subscription.periodEnd;
    case "ACTIVE":
      return subscription.periodEnd;
    case "GRACE":
      return subscription.graceEndsAt;
    default:
      return undefined;
  }
}

export type SubscriptionAction =
  /** Start the free trial. */
  | { kind: "trial" }
  /** An invoice is open: pay it. */
  | { kind: "pay"; invoice: PlatformInvoice }
  /** Ask for the invoice of the next period (the API opens it, or returns the one already open), then pay it. */
  | { kind: "subscribe" };

/**
 * The buttons, from the API's flags and nothing else: the trial when `trialAvailable` and the tutor `canSubscribe`; an open
 * invoice is always payable (the payment core refuses what it must); a new invoice when `canSubscribe`.
 */
export function actionsOf(subscription: ListingSubscription): SubscriptionAction[] {
  const actions: SubscriptionAction[] = [];
  if (subscription.trialAvailable && subscription.canSubscribe) actions.push({ kind: "trial" });
  if (subscription.openInvoice && invoiceKind(subscription.openInvoice) === "open") actions.push({ kind: "pay", invoice: subscription.openInvoice });
  else if (subscription.canSubscribe) actions.push({ kind: "subscribe" });
  return actions;
}

/** The unit after a price ("per month"), only for a billing period this app knows. */
export function billingPeriodOf(code: string | undefined): BillingPeriod | null {
  return BILLING_PERIODS.includes(code as BillingPeriod) ? (code as BillingPeriod) : null;
}

/** A promotion is shown only when the API marks it and sends the standard price to compare with. */
export function promotionOf(price: ListingPrice): { standardMinor: number } | null {
  return price.promotional && typeof price.standardAmountMinor === "number" && typeof price.amountMinor === "number" ? { standardMinor: price.standardAmountMinor } : null;
}

// --- invoices ----------------------------------------------------------------------------------------------------------------

export type InvoiceKind = "open" | "paid" | "expired" | "void";

/** ISSUED and OVERDUE wait for a payment, PAID is the receipt, a VOID one is closed (not paid in time, or voided by the platform). */
export function invoiceKind(invoice: Pick<PlatformInvoice, "status" | "voidReasonCode">): InvoiceKind {
  if (invoice.status === "PAID") return "paid";
  if (invoice.status === "ISSUED" || invoice.status === "OVERDUE") return "open";
  return invoice.voidReasonCode === "EXPIRED" ? "expired" : "void";
}

export const VOID_REASONS = ["REFUNDED", "MISTAKE", "FRAUD", "OTHER"] as const;
export type VoidReason = (typeof VOID_REASONS)[number];

/** A voided invoice's reason in words: a code of the API, never a note. */
export function voidReasonOf(invoice: Pick<PlatformInvoice, "voidReasonCode">): VoidReason | null {
  return VOID_REASONS.includes(invoice.voidReasonCode as VoidReason) ? (invoice.voidReasonCode as VoidReason) : null;
}

export type InvoiceTone = "good" | "warn" | "neutral";

export function invoiceTone(kind: InvoiceKind): InvoiceTone {
  return kind === "paid" ? "good" : kind === "open" ? "warn" : "neutral";
}

/** The invoice after the payment start: only a UUID is ever put into an address. */
export function invoicePath(invoiceId: string): string {
  return `/tutor/invoices/${invoiceId}`;
}
