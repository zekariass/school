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

/** Giving and taking away the bursar and finance-manager roles: the staff permission, as for every role of a school. */
export const canAssignFeeRoles = (permissions: Permissions) => permissions.has(SP.staff);

export type FeesTabId =
  | "invoices"
  | "runs"
  | "schedules"
  | "structures"
  | "assignments"
  | "discounts"
  | "items"
  | "plans"
  | "roles";

/** The route of each tab under `/s/{slug}/fees`. */
export const FEES_TAB_PATH: Record<FeesTabId, string> = {
  invoices: "",
  runs: "runs",
  schedules: "schedules",
  structures: "structures",
  assignments: "assignments",
  discounts: "discounts",
  items: "items",
  plans: "plans",
  roles: "roles",
};

/** The tabs of the fees section for this person, in display order. */
export function feesTabs(permissions: Permissions): FeesTabId[] {
  if (!canReadFees(permissions) && !canAssignFeeRoles(permissions)) return [];
  const tabs: FeesTabId[] = [];
  if (canReadFees(permissions)) tabs.push("invoices", "runs", "schedules", "structures", "assignments", "discounts", "items", "plans");
  if (canAssignFeeRoles(permissions)) tabs.push("roles");
  return tabs;
}

/** The tab a path under the section belongs to (the invoice, statement and run detail pages belong to their list). */
export function activeFeesTab(pathname: string, base: string): FeesTabId {
  const rest = pathname.startsWith(base) ? pathname.slice(base.length).replace(/^\/+/, "") : "";
  const first = rest.split("/")[0] ?? "";
  if (first === "" || first === "invoices" || first === "students") return "invoices";
  const match = (Object.keys(FEES_TAB_PATH) as FeesTabId[]).find((id) => FEES_TAB_PATH[id] === first);
  return match ?? "invoices";
}
