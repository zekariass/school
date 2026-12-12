/**
 * The platform console's tutor marketplace (M49w): listing runs and their history, payouts (requests, tutors' accounts and the
 * methods per country), group classes and home requests, the finance report and the price-floor sample. The API calls, the query
 * keys and the closed code lists; the screens are `components/console/marketplace-*`.
 *
 * Everything shown is the API's data: ids, codes, times and money in minor units. Nothing here names a country, a currency or an
 * amount. Query keys carry ids and codes only (never a note, a name or an account number); the full number of a payout account is a
 * secret read on a button press through a mutation that is dropped at once (`fetchPayoutAccountNumber`, never a query).
 * `components/console/marketplace-privacy.test.ts` checks it.
 */
import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type ListingRun = S["TutorListingRun"];
export type RunStatus = NonNullable<ListingRun["status"]>;
export type DirectoryVisibility = NonNullable<ListingRun["visibility"]>;
export type ListingHistory = S["TutorListingHistory"];
export type ListingActionEntry = S["TutorListingActionEntry"];
export type ListingActionReason = S["TutorListingActionRequest"]["reasonCode"];
export type PriceFloorPreview = S["TutoringPriceFloorPreview"];
export type MediaFormat = NonNullable<PriceFloorPreview["mediaFormat"]>;
export type PayoutMethod = S["TutorPayoutMethod"];
export type PayoutMethodRequest = S["TutorPayoutMethodRequest"];
export type PayoutKind = PayoutMethodRequest["kind"];
export type PayoutAccount = S["TutorPayoutAccount"];
export type AccountStatus = NonNullable<PayoutAccount["status"]>;
export type AccountRejectReason = S["TutorPayoutAccountRejectRequest"]["reasonCode"];
export type Payout = S["TutorPayout"];
export type PayoutStatus = NonNullable<Payout["status"]>;
export type PayoutRejectReason = S["TutorPayoutRejectRequest"]["reasonCode"];
export type PayoutFailReason = S["TutorPayoutFailedRequest"]["reasonCode"];
export type GroupSection = S["TutoringPlatformGroupSection"];
export type SectionStatus = NonNullable<GroupSection["status"]>;
export type GroupEnrolment = S["TutoringPlatformGroupEnrolment"];
export type PlatformCancelReason = S["TutoringPlatformCancelRequest"]["reasonCode"];
export type HomeRequest = S["TutoringPlatformHomeRequest"];
export type TutoringReport = S["TutoringReport"];
export type ReportCount = S["TutoringReportCount"];
export type ReportMoney = S["TutoringReportMoney"];
export type TeachingType = NonNullable<TutoringReport["teachingType"]>;
export type DeliveryMode = NonNullable<TutoringReport["deliveryMode"]>;

/** How long lists stay in memory after the screen is left (one minute). */
export const MARKETPLACE_GC_MS = 60_000;
/** The page size of the lists ("Load more"). */
export const MARKETPLACE_PAGE = 25;

export const RUN_STATUSES = ["TRIALING", "ACTIVE", "PAST_DUE", "SUSPENDED", "EXPIRED", "CANCELLED"] as const satisfies readonly RunStatus[];
export const VISIBILITIES = ["DRAFT", "PENDING_REVIEW", "VISIBLE", "GRACE", "HIDDEN_UNPAID", "REJECTED", "SUSPENDED"] as const satisfies readonly DirectoryVisibility[];
export const LISTING_ACTION_REASONS = [
  "GOODWILL",
  "SERVICE_OUTAGE",
  "PAYMENT_PROBLEM",
  "BILLING_ERROR",
  "POLICY_VIOLATION",
  "UNDER_REVIEW",
  "RESOLVED",
  "OTHER",
] as const satisfies readonly ListingActionReason[];
export const LISTING_ACTIONS = ["EXTEND", "SUSPEND", "REINSTATE"] as const;
export const MEDIA_FORMATS = ["VIDEO", "AUDIO"] as const satisfies readonly MediaFormat[];
export const PAYOUT_STATUSES = ["REQUESTED", "UNDER_REVIEW", "APPROVED", "PAID", "REJECTED", "FAILED", "WITHDRAWN"] as const satisfies readonly PayoutStatus[];
export const PAYOUT_REJECT_REASONS = ["ACCOUNT_PROBLEM", "BALANCE_CHANGED", "UNDER_INVESTIGATION", "DUPLICATE", "NOT_TRANSFERRED", "OTHER"] as const satisfies readonly PayoutRejectReason[];
export const PAYOUT_FAIL_REASONS = ["RETURNED_BY_BANK", "ACCOUNT_CLOSED", "WRONG_ACCOUNT", "OTHER"] as const satisfies readonly PayoutFailReason[];
export const ACCOUNT_STATUSES = ["UNVERIFIED", "VERIFIED", "REJECTED"] as const satisfies readonly AccountStatus[];
export const ACCOUNT_REJECT_REASONS = ["NAME_MISMATCH", "ACCOUNT_NOT_FOUND", "METHOD_NOT_SUPPORTED", "DOCUMENTS_NEEDED", "OTHER"] as const satisfies readonly AccountRejectReason[];
export const PAYOUT_KINDS = ["BANK", "MOBILE_WALLET"] as const satisfies readonly PayoutKind[];
export const SECTION_STATUSES = ["DRAFT", "OPEN", "MIN_REACHED", "FULL", "RUNNING", "COMPLETED", "CANCELLED"] as const satisfies readonly SectionStatus[];
/** The states of a home tutorial request (the API's own list; anything else is shown as its code). */
export const HOME_STATUSES = ["REQUESTED", "PROPOSED", "ACCEPTED", "DECLINED", "COMPLETED", "CANCELLED"] as const;
export const TEACHING_TYPES = ["INDIVIDUAL", "GROUP"] as const satisfies readonly TeachingType[];
export const DELIVERY_MODES = ["ONLINE", "HOME"] as const satisfies readonly DeliveryMode[];

export interface RunFilters {
  status?: RunStatus;
  countryCode?: string;
  /** A tutor's id (a UUID), never a name. */
  tutorId?: string;
}

export interface PayoutFilters {
  status?: PayoutStatus;
  tutorId?: string;
  currencyCode?: string;
}

export interface AccountFilters {
  status?: AccountStatus;
  tutorId?: string;
}

export interface SectionFilters {
  status?: SectionStatus;
  tutorId?: string;
}

export interface HomeFilters {
  status?: string;
  tutorId?: string;
  countryCode?: string;
}

export interface ReportFilters {
  /** `YYYY-MM-DD`, the first day (dates of the country's zone; UTC without a country). */
  from: string;
  /** `YYYY-MM-DD`, the last day. */
  to: string;
  countryCode?: string;
  teachingType?: TeachingType;
  deliveryMode?: DeliveryMode;
}

export interface PriceFloorQuery {
  countryCode: string;
  mediaFormat: MediaFormat;
  minutes: number;
  payingLearners?: number;
}

/** Query keys: ids and codes only. */
export const mk = {
  root: ["marketplace"] as const,
  runs: (filters: RunFilters) => ["marketplace", "runs", filters] as const,
  runsAll: ["marketplace", "runs"] as const,
  history: (tutorId: string) => ["marketplace", "history", tutorId] as const,
  payouts: (filters: PayoutFilters) => ["marketplace", "payouts", filters] as const,
  payoutsAll: ["marketplace", "payouts"] as const,
  accounts: (filters: AccountFilters) => ["marketplace", "accounts", filters] as const,
  accountsAll: ["marketplace", "accounts"] as const,
  methods: (countryCode: string) => ["marketplace", "methods", countryCode] as const,
  methodsAll: ["marketplace", "methods"] as const,
  sections: (filters: SectionFilters) => ["marketplace", "sections", filters] as const,
  sectionsAll: ["marketplace", "sections"] as const,
  section: (sectionId: string) => ["marketplace", "section", sectionId] as const,
  homeRequests: (filters: HomeFilters) => ["marketplace", "home-requests", filters] as const,
  report: (filters: ReportFilters) => ["marketplace", "report", filters] as const,
};

const api = () => getBrowserApi();
const page = (cursor: string | undefined) => ({ ...(cursor ? { cursor } : {}), limit: MARKETPLACE_PAGE });

// --- listing runs ---------------------------------------------------------------------------------------------------

export async function fetchListingRuns(filters: RunFilters, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutors/listing-runs", { params: { query: { ...filters, ...page(cursor) } } }));
}

export async function fetchListingHistory(tutorId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutors/{tutorId}/listing-history", { params: { path: { tutorId } } }));
}

/** Extend a live run by whole days (no `Idempotency-Key`: the API refuses a repeat that no longer fits, and the act is audited). */
export async function extendRun(subscriptionId: string, body: S["TutorListingExtendRequest"]) {
  return unwrap(await api().POST("/api/v1/platform/tutors/listing-runs/{subscriptionId}/extend", { params: { path: { subscriptionId } }, body }));
}

export async function suspendRun(subscriptionId: string, body: S["TutorListingActionRequest"]) {
  return unwrap(await api().POST("/api/v1/platform/tutors/listing-runs/{subscriptionId}/suspend", { params: { path: { subscriptionId } }, body }));
}

export async function reinstateRun(subscriptionId: string, body: S["TutorListingActionRequest"]) {
  return unwrap(await api().POST("/api/v1/platform/tutors/listing-runs/{subscriptionId}/reinstate", { params: { path: { subscriptionId } }, body }));
}

export async function fetchPriceFloor(query: PriceFloorQuery) {
  return unwrap(await api().GET("/api/v1/platform/tutors/price-floor", { params: { query } }));
}

// --- payouts --------------------------------------------------------------------------------------------------------

export async function fetchPayouts(filters: PayoutFilters, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/payouts", { params: { query: { ...filters, ...page(cursor) } } }));
}

const payoutPath = (payoutId: string) => ({ params: { path: { payoutId } } });

export const reviewPayout = async (payoutId: string) => unwrap(await api().POST("/api/v1/platform/tutoring/payouts/{payoutId}/review", payoutPath(payoutId)));
export const approvePayout = async (payoutId: string) => unwrap(await api().POST("/api/v1/platform/tutoring/payouts/{payoutId}/approve", payoutPath(payoutId)));
export const secondApprovePayout = async (payoutId: string) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/payouts/{payoutId}/second-approve", payoutPath(payoutId)));
export const rejectPayout = async (payoutId: string, reasonCode: PayoutRejectReason) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/payouts/{payoutId}/reject", { ...payoutPath(payoutId), body: { reasonCode } }));
export const markPayoutPaid = async (payoutId: string, transferReference: string) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/payouts/{payoutId}/paid", { ...payoutPath(payoutId), body: { transferReference } }));
export const markPayoutFailed = async (payoutId: string, reasonCode: PayoutFailReason) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/payouts/{payoutId}/failed", { ...payoutPath(payoutId), body: { reasonCode } }));

export async function fetchPayoutAccounts(filters: AccountFilters, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/payout-accounts", { params: { query: { ...filters, ...page(cursor) } } }));
}

/**
 * The full number of an UNVERIFIED account: a secret, read only on a button press (audited and rate limited by the API, answered
 * with `Cache-Control: no-store`). Called only from a `useMutation` with `gcTime: 0`, kept in that component's state while shown.
 */
export async function fetchPayoutAccountNumber(accountId: string) {
  return unwrap(
    await api().GET("/api/v1/platform/tutoring/payout-accounts/{accountId}/number", { params: { path: { accountId } }, cache: "no-store" }),
  );
}

export const verifyPayoutAccount = async (accountId: string) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/payout-accounts/{accountId}/verify", { params: { path: { accountId } } }));
export const rejectPayoutAccount = async (accountId: string, reasonCode: AccountRejectReason) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/payout-accounts/{accountId}/reject", { params: { path: { accountId } }, body: { reasonCode } }));

export async function fetchPayoutMethods(countryCode: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/payout-methods", { params: { query: countryCode ? { countryCode } : {} } }));
}

export async function putPayoutMethod(code: string, body: PayoutMethodRequest) {
  return unwrap(await api().PUT("/api/v1/platform/tutoring/payout-methods/{code}", { params: { path: { code } }, body }));
}

// --- classes --------------------------------------------------------------------------------------------------------

export async function fetchGroupSections(filters: SectionFilters, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-sections", { params: { query: { ...filters, ...page(cursor) } } }));
}

export async function fetchGroupSection(sectionId: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/group-sections/{sectionId}", { params: { path: { sectionId } } }));
}

export const cancelGroupSection = async (sectionId: string, reasonCode: PlatformCancelReason) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/group-sections/{sectionId}/cancel", { params: { path: { sectionId } }, body: { reasonCode } }));
export const cancelGroupEnrolment = async (enrolmentId: string, reasonCode: PlatformCancelReason) =>
  unwrap(await api().POST("/api/v1/platform/tutoring/group-enrolments/{enrolmentId}/cancel", { params: { path: { enrolmentId } }, body: { reasonCode } }));

export async function fetchHomeRequests(filters: HomeFilters, cursor?: string) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/home-requests", { params: { query: { ...filters, ...page(cursor) } } }));
}

// --- the report -----------------------------------------------------------------------------------------------------

const reportQuery = (filters: ReportFilters) => ({
  from: filters.from,
  to: filters.to,
  ...(filters.countryCode ? { countryCode: filters.countryCode } : {}),
  ...(filters.teachingType ? { teachingType: filters.teachingType } : {}),
  ...(filters.deliveryMode ? { deliveryMode: filters.deliveryMode } : {}),
});

export async function fetchReport(filters: ReportFilters) {
  return unwrap(await api().GET("/api/v1/platform/tutoring/reports", { params: { query: reportQuery(filters) } }));
}

/** The same report as CSV, through the BFF, handed to the browser as a file: never cached or kept. */
export async function downloadReportCsv(filters: ReportFilters): Promise<Blob> {
  return unwrap(
    await api().GET("/api/v1/platform/tutoring/reports.csv", { params: { query: reportQuery(filters) }, parseAs: "blob", cache: "no-store" }),
  ) as unknown as Blob;
}
