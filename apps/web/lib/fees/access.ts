import { SP } from "@/lib/school/access";

/**
 * What the fee screens show to whom. This only decides which tabs and buttons appear: the API checks every call
 * (`school.fees.read`, `school.fees.manage`, `school.staff.manage` for the finance roles, the two-person rule) and its
 * refusals are shown as it words them. Nothing here derives the two-person rule or a finance permission.
 */
export type Permissions = ReadonlySet<string>;

export const canReadFees = (permissions: Permissions) => permissions.has(SP.feesRead);

/** Set up, assign, schedule, run and cancel: `school.fees.manage`. */
export const canManageFees = (permissions: Permissions) => permissions.has(SP.feesManage);

/** Recording cash, cheques and deposit slips: `school.fees.record` (the bursar). */
export const canRecordPayments = (permissions: Permissions) => permissions.has(SP.feesRecord);

/** Verifying or rejecting a recorded payment: `school.fees.verify`. The API also refuses the recorder (two persons). */
export const canVerifyPayments = (permissions: Permissions) => permissions.has(SP.feesVerify);

/** Voiding a verified payment and its receipt: `school.fees.void`. The API also refuses the recorder. */
export const canVoidPayments = (permissions: Permissions) => permissions.has(SP.feesVoid);

/** The fee reports and their CSV files: `school.fees.report`, held at the school or (for its students only) at a campus. */
export const canSeeFeeReports = (permissions: Permissions) => permissions.has(SP.feesReport);

/** Giving and taking away the bursar and finance-manager roles: the staff permission, as for every role of a school. */
export const canAssignFeeRoles = (permissions: Permissions) => permissions.has(SP.staff);

export type FeesTabId =
  | "invoices"
  | "payments"
  | "cash"
  | "receipts"
  | "credit"
  | "reports"
  | "runs"
  | "schedules"
  | "structures"
  | "assignments"
  | "discounts"
  | "items"
  | "plans"
  | "payouts"
  | "roles";

/** The route of each tab under `/s/{slug}/fees`. */
export const FEES_TAB_PATH: Record<FeesTabId, string> = {
  invoices: "",
  payments: "payments",
  cash: "cash",
  receipts: "receipts",
  credit: "credit",
  reports: "reports",
  runs: "runs",
  schedules: "schedules",
  structures: "structures",
  assignments: "assignments",
  discounts: "discounts",
  items: "items",
  plans: "plans",
  payouts: "payouts",
  roles: "roles",
};

/**
 * The tabs of the fees section for this person, in display order. Payouts (D46) appear only for `school.fees.manage` and only once the
 * API said school payouts are switched on for the school's country (`payoutsOn`, from the payout overview).
 */
export function feesTabs(permissions: Permissions, options: { payoutsOn?: boolean } = {}): FeesTabId[] {
  const tabs: FeesTabId[] = [];
  if (canReadFees(permissions)) tabs.push("invoices", "payments", "cash", "receipts", "credit");
  if (canSeeFeeReports(permissions)) tabs.push("reports");
  if (canReadFees(permissions)) tabs.push("runs", "schedules", "structures", "assignments", "discounts", "items", "plans");
  if (options.payoutsOn === true && canManageFees(permissions)) tabs.push("payouts");
  if (canAssignFeeRoles(permissions)) tabs.push("roles");
  return tabs;
}

/** The tab a path under the section belongs to (a detail page belongs to its list; the statement belongs to the invoices). */
export function activeFeesTab(pathname: string, base: string): FeesTabId {
  const rest = pathname.startsWith(base) ? pathname.slice(base.length).replace(/^\/+/, "") : "";
  const first = rest.split("/")[0] ?? "";
  if (first === "" || first === "invoices" || first === "students") return "invoices";
  const match = (Object.keys(FEES_TAB_PATH) as FeesTabId[]).find((id) => FEES_TAB_PATH[id] === first);
  return match ?? "invoices";
}
