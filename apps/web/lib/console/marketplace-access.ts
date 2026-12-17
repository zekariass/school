/**
 * Pure rules of the marketplace console (M49w): which pages a person sees (from `/me`'s permissions; the API checks every call
 * again), which acts a listing run's status allows, and the checks of what is typed into the filters (a tutor id, a country
 * code, a range of report dates). Nothing here names a country, a currency or a number of days the API owns.
 */
import { P } from "./permissions";
import type { RunStatus } from "./marketplace";

export type MarketplacePage = "overview" | "settings" | "subscriptions" | "payouts" | "classes" | "reports";

export interface MarketplaceTab {
  id: MarketplacePage;
  href: string;
  /** Any one of these opens the page. */
  anyOf: readonly string[];
}

/** The section itself opens for operations or finance. */
export const MARKETPLACE_ACCESS = [P.tutoringManage, P.tutoringFinance] as const;

/**
 * The pages of the section, in the order of the pills. Settings go through the platform settings API, which needs
 * `platform.settings.manage` (money keys also finance, switches also operations: the API answers per card). Payouts and the report
 * are finance's, group classes and home requests operations'.
 */
export const MARKETPLACE_TABS: readonly MarketplaceTab[] = [
  { id: "overview", href: "/platform/marketplace", anyOf: MARKETPLACE_ACCESS },
  { id: "settings", href: "/platform/marketplace/settings", anyOf: [P.settingsManage] },
  { id: "subscriptions", href: "/platform/marketplace/subscriptions", anyOf: MARKETPLACE_ACCESS },
  { id: "payouts", href: "/platform/marketplace/payouts", anyOf: [P.tutoringFinance] },
  { id: "classes", href: "/platform/marketplace/classes", anyOf: [P.tutoringManage] },
  { id: "reports", href: "/platform/marketplace/reports", anyOf: [P.tutoringFinance] },
];

const holds = (permissions: ReadonlySet<string>, anyOf: readonly string[]) => anyOf.some((p) => permissions.has(p));

/** True when the person may open the marketplace section at all. */
export function canOpenMarketplace(permissions: ReadonlySet<string>): boolean {
  return holds(permissions, MARKETPLACE_ACCESS);
}

/** The pages this person sees (none without the section's own permission). */
export function marketplaceTabs(permissions: ReadonlySet<string>): MarketplaceTab[] {
  if (!canOpenMarketplace(permissions)) return [];
  return MARKETPLACE_TABS.filter((tab) => holds(permissions, tab.anyOf));
}

/** True when the person may open this page. */
export function canOpenPage(permissions: ReadonlySet<string>, id: MarketplacePage): boolean {
  return marketplaceTabs(permissions).some((tab) => tab.id === id);
}

/** The page a path belongs to (the active pill); a tutor's history belongs to the subscriptions. */
export function activeMarketplacePage(pathname: string): MarketplacePage | null {
  const match = [...MARKETPLACE_TABS].reverse().find((tab) => pathname === tab.href || pathname.startsWith(`${tab.href}/`));
  return match?.id ?? null;
}

/** The other console pages of the marketplace a landing tile links to, each with the permission that opens it. */
export const RELATED_PAGES = [
  { id: "bookings", href: "/platform/tutoring/bookings", anyOf: MARKETPLACE_ACCESS },
  { id: "refunds", href: "/platform/tutoring/refunds", anyOf: [P.tutoringFinance] },
  { id: "prices", href: "/platform/billing", anyOf: [P.billingManage] },
] as const;

export function relatedPages(permissions: ReadonlySet<string>) {
  return RELATED_PAGES.filter((page) => holds(permissions, page.anyOf));
}

// --- listing runs ---------------------------------------------------------------------------------------------------

export interface RunActions {
  extend: boolean;
  suspend: boolean;
  reinstate: boolean;
}

/** A live run (trial, paid or in grace) can be extended or suspended; a suspended one reinstated. The API answers 409 otherwise. */
export function runActions(status: RunStatus | undefined, canManage: boolean): RunActions {
  const live = status === "TRIALING" || status === "ACTIVE" || status === "PAST_DUE";
  return { extend: canManage && live, suspend: canManage && live, reinstate: canManage && status === "SUSPENDED" };
}

/** The bounds the API takes for an extension, in days. */
export const EXTEND_MIN_DAYS = 1;
export const EXTEND_MAX_DAYS = 366;
/** The longest note of a listing act, in characters. */
export const ACTION_NOTE_MAX = 500;

/** The days typed into the extension dialog, or null when they are not a whole number within the API's bounds. */
export function parseExtendDays(text: string): number | null {
  const trimmed = text.trim();
  if (!/^\d{1,3}$/.test(trimmed)) return null;
  const days = Number(trimmed);
  return days >= EXTEND_MIN_DAYS && days <= EXTEND_MAX_DAYS ? days : null;
}

/** True when a note fits (characters, not UTF-16 units). */
export function noteFits(note: string, max = ACTION_NOTE_MAX): boolean {
  return [...note.trim()].length <= max;
}

// --- filters --------------------------------------------------------------------------------------------------------

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** A typed tutor id for a filter: the trimmed UUID, "" for none, or null when it is not one (the filter is then not applied). */
export function tutorIdFilter(text: string): string | null {
  const trimmed = text.trim();
  if (trimmed === "") return "";
  return UUID.test(trimmed) ? trimmed.toLowerCase() : null;
}

/** A typed country or currency code for a filter: upper case, `length` letters, "" for none, or null when it is not one. */
export function codeFilter(text: string, length: 2 | 3): string | null {
  const trimmed = text.trim().toUpperCase();
  if (trimmed === "") return "";
  return new RegExp(`^[A-Z]{${length}}$`).test(trimmed) ? trimmed : null;
}

// --- report dates ---------------------------------------------------------------------------------------------------

/** The longest range the API reports on, in days (first and last day included). */
export const REPORT_MAX_DAYS = 366;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

function dayNumber(iso: string): number | null {
  if (!ISO_DATE.test(iso)) return null;
  const ms = Date.parse(`${iso}T00:00:00Z`);
  if (Number.isNaN(ms) || new Date(ms).toISOString().slice(0, 10) !== iso) return null;
  return Math.round(ms / 86_400_000);
}

/** The default range of the report: the 30 days that end with `today` (a `YYYY-MM-DD` of the display zone). */
export function defaultReportRange(today: string): { from: string; to: string } {
  const end = dayNumber(today) ?? Math.floor(Date.now() / 86_400_000);
  const day = (n: number) => new Date(n * 86_400_000).toISOString().slice(0, 10);
  return { from: day(end - 29), to: day(end) };
}

export type RangeProblem = "invalid" | "order" | "tooLong";

/** What is wrong with a range of report dates, or null (the API checks it again: 400 `tutoring.report_range_invalid`). */
export function reportRangeProblem(from: string, to: string): RangeProblem | null {
  const a = dayNumber(from);
  const b = dayNumber(to);
  if (a === null || b === null) return "invalid";
  if (a > b) return "order";
  return b - a + 1 > REPORT_MAX_DAYS ? "tooLong" : null;
}
