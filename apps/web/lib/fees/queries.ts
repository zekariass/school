import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, unwrap } from "@/lib/api-error";

type S = components["schemas"];

export type FeeItem = S["FeeItemView"];
export type FeeItemRequest = S["FeeItemRequest"];
export type FeeStructure = S["FeeStructureView"];
export type FeeStructureRequest = S["FeeStructureRequest"];
export type StructureItem = S["StructureItemView"];
export type StructureItemRequest = S["StructureItemRequest"];
export type PaymentPlan = S["PaymentPlanView"];
export type PaymentPlanRequest = S["PaymentPlanRequest"];
export type InstallmentShare = S["InstallmentShare"];
export type Assignment = S["FeeAssignmentView"];
export type AssignmentRequest = S["FeeAssignmentRequest"];
export type BulkAssignmentRequest = S["BulkAssignmentRequest"];
export type Discount = S["DiscountView"];
export type DiscountRequest = S["DiscountRequest"];
export type Schedule = S["ScheduleView"];
export type ScheduleRequest = S["ScheduleRequest"];
export type Run = S["RunView"];
export type ManualRunRequest = S["ManualRunRequest"];
export type RunException = S["RunExceptionView"];
export type InvoiceSummary = S["InvoiceSummary"];
export type Invoice = S["InvoiceView"];
export type InvoiceStatus = Invoice["status"];
export type Statement = S["StatementView"];
export type FeeRole = S["FeeRoleView"];
export type FeeRoleCode = FeeRole["role"];
export type BillingCycle = S["StructureItemRequest"]["billingCycle"];
export type FeeCategory = S["FeeItemRequest"]["category"];
export type DiscountReason = S["DiscountRequest"]["reasonCode"];
export type CancelReason = S["CancelInvoiceRequest"]["reasonCode"];
export type ChildBalance = S["ChildBalanceView"];
export type GuardianInvoice = S["GuardianInvoiceSummary"];
export type GuardianInvoiceDetail = S["GuardianInvoiceView"];
export type ManualPayment = S["FeeManualPaymentView"];
export type ManualPaymentRequest = S["FeeManualPaymentRequest"];
export type ManualPaymentStatus = ManualPayment["status"];
export type ManualPaymentMethod = ManualPayment["method"];
export type RejectionReason = S["FeeManualPaymentRejectRequest"]["reasonCode"];
export type VoidReason = S["FeeManualPaymentVoidRequest"]["reasonCode"];
export type CashSession = S["FeeCashSessionView"];
export type CashCount = S["FeeCashCountView"];
export type CashSessionStatus = CashSession["status"];
export type CashDifferenceReason = NonNullable<S["FeeCashSessionCloseRequest"]["differenceReasonCode"]>;
export type CashRejectionReason = S["FeeCashSessionRejectRequest"]["reasonCode"];
export type CashAbsenceReason = S["FeeCashSessionCloseForCashierRequest"]["absenceReasonCode"];
export type CashSessionCloseForCashierRequest = S["FeeCashSessionCloseForCashierRequest"];
export type CashSessionOpenRequest = S["FeeCashSessionOpenRequest"];
export type CashSessionCloseRequest = S["FeeCashSessionCloseRequest"];
export type Receipt = S["FeeReceiptView"];
export type GuardianReceipt = S["GuardianReceiptView"];
export type ReceiptLine = S["FeeReceiptLine"];
export type ReceiptStatus = Receipt["status"];
export type ReceiptMethod = Receipt["method"];
export type Credit = S["FeeCreditView"];
export type CreditKind = S["FeeCreditEntry"]["kind"];
export type CreditBalance = S["FeeCreditBalance"];
export type CreditApplication = S["FeeCreditApplicationView"];
export type CreditApplicationRequest = S["FeeCreditApplicationRequest"];
export type CreditApplicationStatus = CreditApplication["status"];
export type CreditReturn = S["FeeCreditReturnView"];
export type CreditReturnRequest = S["FeeCreditReturnRequest"];
export type CreditReturnStatus = CreditReturn["status"];
export type CreditReturnMethod = CreditReturn["method"];
export type CreditStatus = CreditApplicationStatus | CreditReturnStatus;
export type CreditRejectionReason = S["FeeCreditRejectRequest"]["reasonCode"];
export type CreditVoidReason = S["FeeCreditVoidRequest"]["reasonCode"];
export type GuardianCredit = S["GuardianFeeCreditView"];

export const BILLING_CYCLES: readonly BillingCycle[] = ["ONCE", "MONTHLY", "TERMLY", "YEARLY"];
export const FEE_CATEGORIES: readonly FeeCategory[] = ["TUITION", "TRANSPORT", "MEALS", "REGISTRATION", "UNIFORM", "OTHER"];
export const DISCOUNT_REASONS: readonly DiscountReason[] = ["SIBLING", "SCHOLARSHIP", "STAFF_CHILD", "HARDSHIP", "OTHER"];
export const CANCEL_REASONS: readonly CancelReason[] = ["ERROR", "DUPLICATE", "WITHDRAWN", "OTHER"];
export const INVOICE_STATUSES: readonly InvoiceStatus[] = ["ISSUED", "PARTIALLY_PAID", "PAID", "OVERDUE", "VOID", "CANCELLED"];
export const FEE_ROLES: readonly FeeRoleCode[] = ["BURSAR", "FINANCE_MANAGER"];
export const MANUAL_METHODS: readonly ManualPaymentMethod[] = ["CASH", "CHEQUE", "BANK_DEPOSIT_SLIP"];
export const MANUAL_STATUSES: readonly ManualPaymentStatus[] = ["PENDING", "VERIFIED", "REJECTED", "VOIDED"];
export const REJECTION_REASONS: readonly RejectionReason[] = ["NOT_RECEIVED", "WRONG_AMOUNT", "WRONG_STUDENT", "DUPLICATE", "OTHER"];
export const VOID_REASONS: readonly VoidReason[] = ["ERROR", "DUPLICATE", "WRONG_STUDENT", "BOUNCED", "RETURNED", "OTHER"];
export const CASH_SESSION_STATUSES: readonly CashSessionStatus[] = ["OPEN", "CLOSED", "REJECTED", "SIGNED_OFF"];
export const CASH_DIFFERENCE_REASONS: readonly CashDifferenceReason[] = ["WRONG_CHANGE", "ENTRY_ERROR", "UNRECORDED_MONEY", "CASH_PAID_OUT", "MISSING_CASH", "OTHER"];
export const CASH_ABSENCE_REASONS: readonly CashAbsenceReason[] = ["CASHIER_UNAVAILABLE", "CASHIER_LEFT", "ACCESS_REMOVED", "OTHER"];
export const CASH_REJECTION_REASONS: readonly CashRejectionReason[] = ["RECOUNT_NEEDED", "ENTRY_WRONG", "DIFFERENCE_UNEXPLAINED", "MONEY_NOT_HANDED_OVER", "OTHER"];
export const RECEIPT_METHODS: readonly ReceiptMethod[] = ["ONLINE", "CASH", "CHEQUE", "BANK_DEPOSIT_SLIP"];
export const RECEIPT_STATUSES: readonly ReceiptStatus[] = ["ISSUED", "VOIDED"];
export const CREDIT_KINDS: readonly CreditKind[] = ["OVERPAYMENT", "APPLIED", "RETURNED", "REVERSAL"];
export const CREDIT_APPLICATION_STATUSES: readonly CreditApplicationStatus[] = ["PENDING", "APPLIED", "REJECTED", "VOIDED"];
export const CREDIT_RETURN_STATUSES: readonly CreditReturnStatus[] = ["PENDING", "VERIFIED", "REJECTED", "VOIDED"];
export const CREDIT_RETURN_METHODS: readonly CreditReturnMethod[] = ["MOBILE_MONEY", "BANK_TRANSFER", "CHEQUE", "CASH"];

/** Page size of the fee lists ("Load more"). */
export const FEES_PAGE = 25;
/** Children's money data is kept in memory for three minutes after its screen is left (never persisted). */
export const FEES_GC_MS = 3 * 60_000;

const api = () => getBrowserApi();

/** Query keys. Everything about fees sits under `fk` and is memory only. */
export const fk = {
  all: (schoolId: string) => ["fees", schoolId] as const,
  availability: (schoolId: string) => ["fees", schoolId, "availability"] as const,
  students: (schoolId: string, filters: object = {}) => ["fees", schoolId, "students", filters] as const,
  items: (schoolId: string, filters: object = {}) => ["fees", schoolId, "items", filters] as const,
  structures: (schoolId: string, filters: object = {}) => ["fees", schoolId, "structures", filters] as const,
  plans: (schoolId: string, filters: object = {}) => ["fees", schoolId, "plans", filters] as const,
  assignments: (schoolId: string, filters: object = {}) => ["fees", schoolId, "assignments", filters] as const,
  discounts: (schoolId: string, filters: object = {}) => ["fees", schoolId, "discounts", filters] as const,
  schedules: (schoolId: string, filters: object = {}) => ["fees", schoolId, "schedules", filters] as const,
  runs: (schoolId: string, filters: object = {}) => ["fees", schoolId, "runs", filters] as const,
  run: (schoolId: string, runId: string) => ["fees", schoolId, "run", runId] as const,
  runExceptions: (schoolId: string, runId: string) => ["fees", schoolId, "run", runId, "exceptions"] as const,
  invoices: (schoolId: string, filters: object = {}) => ["fees", schoolId, "invoices", filters] as const,
  invoice: (schoolId: string, invoiceId: string) => ["fees", schoolId, "invoice", invoiceId] as const,
  statement: (schoolId: string, studentId: string) => ["fees", schoolId, "statement", studentId] as const,
  roles: (schoolId: string) => ["fees", schoolId, "roles"] as const,
  manualPayments: (schoolId: string, filters: object = {}) => ["fees", schoolId, "manual-payments", filters] as const,
  manualPayment: (schoolId: string, paymentId: string) => ["fees", schoolId, "manual-payment", paymentId] as const,
  cashSessions: (schoolId: string, filters: object = {}) => ["fees", schoolId, "cash-sessions", filters] as const,
  cashSession: (schoolId: string, sessionId: string) => ["fees", schoolId, "cash-session", sessionId] as const,
  receipts: (schoolId: string, filters: object = {}) => ["fees", schoolId, "receipts", filters] as const,
  receipt: (schoolId: string, receiptId: string) => ["fees", schoolId, "receipt", receiptId] as const,
  credit: (schoolId: string, studentId: string) => ["fees", schoolId, "credit", studentId] as const,
  creditApplications: (schoolId: string, filters: object = {}) => ["fees", schoolId, "credit-applications", filters] as const,
  creditApplication: (schoolId: string, applicationId: string) => ["fees", schoolId, "credit-application", applicationId] as const,
  creditReturns: (schoolId: string, filters: object = {}) => ["fees", schoolId, "credit-returns", filters] as const,
  creditPending: (schoolId: string) => ["fees", schoolId, "credit-pending"] as const,
  creditReturn: (schoolId: string, returnId: string) => ["fees", schoolId, "credit-return", returnId] as const,
  reportAccess: (schoolId: string) => ["fees", schoolId, "report", "access"] as const,
  report: (schoolId: string, kind: string, filters: object = {}) => ["fees", schoolId, "report", kind, filters] as const,
  /** The guardian's side, across schools. */
  family: ["fees", "family"] as const,
  familyBalances: ["fees", "family", "balances"] as const,
  familyInvoices: (studentId?: string) => ["fees", "family", "invoices", studentId ?? "all"] as const,
  familyInvoice: (invoiceId: string) => ["fees", "family", "invoice", invoiceId] as const,
  familyAny: ["fees", "family", "any"] as const,
  familyReceipts: (studentId?: string) => ["fees", "family", "receipts", studentId ?? "all"] as const,
  familyReceipt: (receiptId: string) => ["fees", "family", "receipt", receiptId] as const,
  familyCredits: (studentId?: string) => ["fees", "family", "credits", studentId ?? "all"] as const,
};

const path = (schoolId: string) => ({ path: { schoolId } });

/**
 * Whether the school has fees switched on, learned the only way the API offers: the feature answers 403 `fee.feature_disabled`
 * to every staff call while it is off (there is no capabilities endpoint). One cheap read (a page of one fee item). `true` for
 * an answer, `false` for the disabled refusal and for 403/404 (no access); anything else is an error to retry.
 */
export async function fetchFeesAvailable(schoolId: string): Promise<boolean> {
  try {
    unwrap(
      await api().GET("/api/v1/schools/{schoolId}/fees/items", { params: { ...path(schoolId), query: { limit: 1 } } }),
    );
    return true;
  } catch (error) {
    if (error instanceof ApiRequestError && (error.status === 403 || error.status === 404)) return false;
    throw error;
  }
}

/** True when a failed call is the "fees are not switched on for this school" refusal. */
export function isFeatureDisabled(error: unknown): boolean {
  return error instanceof ApiRequestError && error.problem?.code === "fee.feature_disabled";
}

/**
 * The fee desk's student picker (`school.fees.read`, `.manage` or `.record`): bursars and finance managers may not list the school's
 * students, so the fee screens search here. The answer is an id, the name, the class names and the campus name, nothing else.
 */
export const fetchFeeStudents = async (schoolId: string, filters: { q?: string; includeFormer?: boolean }, cursor?: string, limit = 20) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/student-search", {
      params: { ...path(schoolId), query: { q: filters.q || undefined, includeFormer: filters.includeFormer || undefined, cursor, limit } },
    }),
  );

export const fetchItems = async (schoolId: string, filters: { active?: boolean }, cursor?: string, limit = FEES_PAGE) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/items", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }));

export const fetchStructures = async (
  schoolId: string,
  filters: { academicYearId?: string; status?: "DRAFT" | "ACTIVE" | "ARCHIVED" },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/structures", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchPlans = async (schoolId: string, filters: { active?: boolean }, cursor?: string, limit = FEES_PAGE) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/payment-plans", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchAssignments = async (
  schoolId: string,
  filters: { studentId?: string; feeStructureId?: string; status?: "ACTIVE" | "ENDED" },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/assignments", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchDiscounts = async (
  schoolId: string,
  filters: { studentId?: string; status?: "ACTIVE" | "ENDED" },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/discounts", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchSchedules = async (
  schoolId: string,
  filters: { feeStructureId?: string; status?: Schedule["status"] },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/schedules", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export interface RunFilters {
  trigger?: Run["trigger"];
  dryRun?: boolean;
  status?: Run["status"];
}

export const fetchRuns = async (schoolId: string, filters: RunFilters, cursor?: string, limit = FEES_PAGE) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/runs", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }));

export const fetchRun = async (schoolId: string, runId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/runs/{runId}", { params: { path: { schoolId, runId } } }));

export const fetchRunExceptions = async (schoolId: string, runId: string, cursor?: string, limit = 50) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/runs/{runId}/exceptions", {
      params: { path: { schoolId, runId }, query: { cursor, limit } },
    }),
  );

export interface InvoiceFilters {
  studentId?: string;
  status?: InvoiceStatus;
  runId?: string;
  dueFrom?: string;
  dueTo?: string;
}

export const fetchInvoices = async (schoolId: string, filters: InvoiceFilters, cursor?: string, limit = FEES_PAGE) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/invoices", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }));

export const fetchInvoice = async (schoolId: string, invoiceId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/invoices/{invoiceId}", { params: { path: { schoolId, invoiceId } } }));

export const fetchStatement = async (schoolId: string, studentId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/students/{studentId}/statement", { params: { path: { schoolId, studentId } } }),
  );

export const fetchFeeRoles = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/roles", { params: path(schoolId) }));

export const fetchManualPayments = async (
  schoolId: string,
  filters: { status?: ManualPaymentStatus; studentId?: string; cashSessionId?: string },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/manual-payments", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchManualPayment = async (schoolId: string, paymentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/manual-payments/{paymentId}", { params: { path: { schoolId, paymentId } } }));

export const fetchCashSessions = async (
  schoolId: string,
  filters: { status?: CashSessionStatus; mine?: boolean },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/cash-sessions", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }));

export const fetchCashSession = async (schoolId: string, sessionId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/cash-sessions/{sessionId}", { params: { path: { schoolId, sessionId } } }));

export const fetchReceipts = async (
  schoolId: string,
  filters: { studentId?: string; status?: ReceiptStatus },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/receipts", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }));

export const fetchReceipt = async (schoolId: string, receiptId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/receipts/{receiptId}", { params: { path: { schoolId, receiptId } } }));

export const fetchCredit = async (schoolId: string, studentId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/students/{studentId}/credit", { params: { path: { schoolId, studentId } } }));

export const fetchCreditPending = async (schoolId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/credit-pending-count", { params: path(schoolId) }));

export const fetchCreditApplications = async (
  schoolId: string,
  filters: { status?: CreditApplicationStatus; studentId?: string },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/credit-applications", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchCreditApplication = async (schoolId: string, applicationId: string) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/credit-applications/{applicationId}", { params: { path: { schoolId, applicationId } } }),
  );

export const fetchCreditReturns = async (
  schoolId: string,
  filters: { status?: CreditReturnStatus; studentId?: string },
  cursor?: string,
  limit = FEES_PAGE,
) =>
  unwrap(
    await api().GET("/api/v1/schools/{schoolId}/fees/credit-returns", { params: { ...path(schoolId), query: { ...filters, cursor, limit } } }),
  );

export const fetchCreditReturn = async (schoolId: string, returnId: string) =>
  unwrap(await api().GET("/api/v1/schools/{schoolId}/fees/credit-returns/{returnId}", { params: { path: { schoolId, returnId } } }));

// --- the guardian's side ---------------------------------------------------------------------------------------------

export const fetchFamilyReceipts = async (studentId: string | undefined, cursor?: string, limit = FEES_PAGE) =>
  unwrap(await api().GET("/api/v1/me/fees/receipts", { params: { query: { studentId, cursor, limit } } }));

export const fetchFamilyReceipt = async (receiptId: string) =>
  unwrap(await api().GET("/api/v1/me/fees/receipts/{receiptId}", { params: { path: { receiptId } } }));

export const fetchFamilyBalances = async () => unwrap(await api().GET("/api/v1/me/fees/balances"));

export const fetchFamilyInvoices = async (studentId: string | undefined, cursor?: string, limit = FEES_PAGE) =>
  unwrap(await api().GET("/api/v1/me/fees/invoices", { params: { query: { studentId, cursor, limit } } }));

export const fetchFamilyInvoice = async (invoiceId: string) =>
  unwrap(await api().GET("/api/v1/me/fees/invoices/{invoiceId}", { params: { path: { invoiceId } } }));

export const fetchFamilyCredits = async (studentId: string | undefined) =>
  unwrap(await api().GET("/api/v1/me/fees/credits", { params: { query: { studentId } } }));
