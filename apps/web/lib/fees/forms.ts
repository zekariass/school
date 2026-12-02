import { parseMoney, percentToBps } from "./money";
import type {
  AssignmentRequest,
  BillingCycle,
  BulkAssignmentRequest,
  DiscountReason,
  DiscountRequest,
  FeeCategory,
  FeeItemRequest,
  FeeStructureRequest,
  ManualRunRequest,
  PaymentPlanRequest,
  ScheduleRequest,
  StructureItemRequest,
} from "./queries";

/**
 * The form logic of the fee screens as pure functions: what a person typed (strings) into the request the API takes, or
 * the fields that are wrong. An error is a key under `school.fees.validation`. The API validates again and its own
 * messages are shown when it refuses; nothing here is policy.
 */
export type FormError = "required" | "amount" | "percent" | "number" | "range" | "date" | "order" | "sharesTotal" | "tooMany" | "duplicate" | "pickOne";

export type Built<T> = { ok: true; body: T } | { ok: false; errors: Record<string, FormError> };

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
const blank = (value: string | undefined | null) => !value || value.trim() === "";

function done<T>(errors: Record<string, FormError>, body: () => T): Built<T> {
  return Object.keys(errors).length > 0 ? { ok: false, errors } : { ok: true, body: body() };
}

/** A whole number between `min` and `max` typed in a field, or null. */
export function wholeNumber(text: string, min: number, max: number): number | null {
  if (!/^\d{1,9}$/.test(text.trim())) return null;
  const n = Number(text.trim());
  return n >= min && n <= max ? n : null;
}

function date(value: string, errors: Record<string, FormError>, field: string, requiredField: boolean) {
  if (blank(value)) {
    if (requiredField) errors[field] = "required";
  } else if (!ISO_DATE.test(value)) {
    errors[field] = "date";
  }
}

// --- fee items -------------------------------------------------------------------------------------------------------

export interface ItemForm {
  name: string;
  amount: string;
  category: FeeCategory;
  academicYearId: string;
  academicPeriodId: string;
}

export const MAX_NAME = 120;

export function buildItem(form: ItemForm, currency: string): Built<FeeItemRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.name)) errors.name = "required";
  const amount = parseMoney(form.amount, currency);
  if (blank(form.amount)) errors.amount = "required";
  else if (amount === null) errors.amount = "amount";
  return done(errors, () => ({
    name: form.name.trim(),
    amountMinor: amount!,
    category: form.category,
    ...(form.academicYearId ? { academicYearId: form.academicYearId } : {}),
    ...(form.academicPeriodId ? { academicPeriodId: form.academicPeriodId } : {}),
  }));
}

// --- payment plans ---------------------------------------------------------------------------------------------------

export interface PlanRowForm {
  /** Days after the invoice's issue date. */
  dueOffsetDays: string;
  /** Share of the invoice in percent ("25", "33.33"). */
  percent: string;
}

export interface PlanForm {
  name: string;
  rows: PlanRowForm[];
}

export const MAX_INSTALLMENTS = 12;

/** The shares of a plan in basis points, or null for a row that is not a share. */
export function planTotalBps(rows: readonly PlanRowForm[]): number {
  return rows.reduce((sum, row) => sum + (percentToBps(row.percent) ?? 0), 0);
}

export function buildPlan(form: PlanForm): Built<PaymentPlanRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.name)) errors.name = "required";
  if (form.rows.length === 0) errors.rows = "required";
  else if (form.rows.length > MAX_INSTALLMENTS) errors.rows = "tooMany";
  form.rows.forEach((row, index) => {
    if (wholeNumber(row.dueOffsetDays, 0, 3650) === null) errors[`rows.${index}.days`] = "number";
    const bps = percentToBps(row.percent);
    if (bps === null || bps === 0) errors[`rows.${index}.percent`] = "percent";
  });
  if (!errors.rows && Object.keys(errors).every((key) => !key.startsWith("rows.")) && planTotalBps(form.rows) !== 10_000) {
    errors.total = "sharesTotal";
  }
  return done(errors, () => ({
    name: form.name.trim(),
    installments: form.rows.map((row) => ({
      dueOffsetDays: Number(row.dueOffsetDays.trim()),
      shareBps: percentToBps(row.percent)!,
    })),
  }));
}

// --- structures ------------------------------------------------------------------------------------------------------

export interface StructureItemForm {
  feeItemId: string;
  billingCycle: BillingCycle;
  optional: boolean;
}

export interface StructureForm {
  name: string;
  academicYearId: string;
  gradeLevelId: string;
  campusId: string;
  items: StructureItemForm[];
}

export function buildStructure(form: StructureForm): Built<FeeStructureRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.name)) errors.name = "required";
  if (blank(form.academicYearId)) errors.academicYearId = "required";
  const ids = form.items.map((item) => item.feeItemId);
  form.items.forEach((item, index) => {
    if (blank(item.feeItemId)) errors[`items.${index}`] = "pickOne";
  });
  if (!Object.keys(errors).some((key) => key.startsWith("items.")) && new Set(ids).size !== ids.length) errors.items = "duplicate";
  return done(errors, () => ({
    name: form.name.trim(),
    academicYearId: form.academicYearId,
    ...(form.gradeLevelId ? { gradeLevelId: form.gradeLevelId } : {}),
    ...(form.campusId ? { campusId: form.campusId } : {}),
    items: form.items.map<StructureItemRequest>((item) => ({
      feeItemId: item.feeItemId,
      billingCycle: item.billingCycle,
      optional: item.optional,
    })),
  }));
}

// --- billing schedules -----------------------------------------------------------------------------------------------

export interface ScheduleForm {
  feeStructureId: string;
  cycle: BillingCycle;
  dayOfMonth: string;
  dueAfterDays: string;
  startsOn: string;
  endsOn: string;
}

/** Days of the month a monthly schedule may bill on (the API keeps to 1 to 28 so that every month has the day). */
export const DAY_OF_MONTH = { min: 1, max: 28 } as const;

export function buildSchedule(form: ScheduleForm): Built<ScheduleRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.feeStructureId)) errors.feeStructureId = "required";
  date(form.startsOn, errors, "startsOn", true);
  date(form.endsOn, errors, "endsOn", false);
  if (!errors.startsOn && !errors.endsOn && !blank(form.endsOn) && form.endsOn < form.startsOn) errors.endsOn = "order";
  if (form.cycle === "MONTHLY" && wholeNumber(form.dayOfMonth, DAY_OF_MONTH.min, DAY_OF_MONTH.max) === null) errors.dayOfMonth = "range";
  if (!blank(form.dueAfterDays) && wholeNumber(form.dueAfterDays, 0, 365) === null) errors.dueAfterDays = "range";
  return done(errors, () => ({
    feeStructureId: form.feeStructureId,
    cycle: form.cycle,
    startsOn: form.startsOn,
    ...(form.cycle === "MONTHLY" ? { dayOfMonth: Number(form.dayOfMonth.trim()) } : {}),
    ...(blank(form.dueAfterDays) ? {} : { dueAfterDays: Number(form.dueAfterDays.trim()) }),
    ...(blank(form.endsOn) ? {} : { endsOn: form.endsOn }),
  }));
}

/** An edit of a DRAFT schedule: only what the form can change. */
export function buildScheduleUpdate(form: ScheduleForm): Built<{ startsOn: string; endsOn?: string; dayOfMonth?: number; dueAfterDays?: number }> {
  const built = buildSchedule(form);
  if (!built.ok) return built;
  const { startsOn, endsOn, dayOfMonth, dueAfterDays } = built.body;
  return { ok: true, body: { startsOn, ...(endsOn ? { endsOn } : {}), ...(dayOfMonth !== undefined ? { dayOfMonth } : {}), ...(dueAfterDays !== undefined ? { dueAfterDays } : {}) } };
}

// --- assignments and discounts ---------------------------------------------------------------------------------------

export interface AssignmentForm {
  studentId: string;
  feeStructureId: string;
  paymentPlanId: string;
  effectiveOn: string;
  optionalItemIds: string[];
}

export function buildAssignment(form: AssignmentForm): Built<AssignmentRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.studentId)) errors.studentId = "required";
  if (blank(form.feeStructureId)) errors.feeStructureId = "required";
  date(form.effectiveOn, errors, "effectiveOn", false);
  return done(errors, () => ({
    studentId: form.studentId,
    feeStructureId: form.feeStructureId,
    ...(form.paymentPlanId ? { paymentPlanId: form.paymentPlanId } : {}),
    ...(form.effectiveOn ? { effectiveOn: form.effectiveOn } : {}),
    ...(form.optionalItemIds.length > 0 ? { optionalItemIds: form.optionalItemIds } : {}),
  }));
}

export type BulkTarget = "grade" | "class";

export interface BulkForm {
  feeStructureId: string;
  target: BulkTarget;
  targetId: string;
  paymentPlanId: string;
  effectiveOn: string;
}

export function buildBulk(form: BulkForm): Built<BulkAssignmentRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.feeStructureId)) errors.feeStructureId = "required";
  if (blank(form.targetId)) errors.targetId = "required";
  date(form.effectiveOn, errors, "effectiveOn", false);
  return done(errors, () => ({
    feeStructureId: form.feeStructureId,
    ...(form.target === "grade" ? { gradeLevelId: form.targetId } : { classId: form.targetId }),
    ...(form.paymentPlanId ? { paymentPlanId: form.paymentPlanId } : {}),
    ...(form.effectiveOn ? { effectiveOn: form.effectiveOn } : {}),
  }));
}

export interface DiscountForm {
  studentId: string;
  type: "PERCENT" | "FIXED";
  percent: string;
  amount: string;
  feeItemId: string;
  reasonCode: DiscountReason;
  validFrom: string;
  validTo: string;
}

export function buildDiscount(form: DiscountForm, currency: string): Built<DiscountRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.studentId)) errors.studentId = "required";
  let bps: number | null = null;
  let amount: number | null = null;
  if (form.type === "PERCENT") {
    bps = percentToBps(form.percent);
    if (blank(form.percent)) errors.percent = "required";
    else if (bps === null || bps === 0) errors.percent = "percent";
  } else {
    amount = parseMoney(form.amount, currency);
    if (blank(form.amount)) errors.amount = "required";
    else if (amount === null || amount === 0) errors.amount = "amount";
  }
  date(form.validFrom, errors, "validFrom", true);
  date(form.validTo, errors, "validTo", false);
  if (!errors.validFrom && !errors.validTo && !blank(form.validTo) && form.validTo < form.validFrom) errors.validTo = "order";
  return done(errors, () => ({
    studentId: form.studentId,
    type: form.type,
    reasonCode: form.reasonCode,
    validFrom: form.validFrom,
    ...(form.type === "PERCENT" ? { valueBps: bps! } : { amountMinor: amount! }),
    ...(form.feeItemId ? { feeItemId: form.feeItemId } : {}),
    ...(blank(form.validTo) ? {} : { validTo: form.validTo }),
  }));
}

// --- manual invoice runs ---------------------------------------------------------------------------------------------

export interface RunForm {
  feeStructureId: string;
  billingCycle: BillingCycle;
  periodDate: string;
  dueAfterDays: string;
}

/** A dry run (nothing is written) or, with the dry run's id, the real run that waits for a second person. */
export function buildRun(form: RunForm, mode: { dryRun: true } | { dryRun: false; dryRunId: string }): Built<ManualRunRequest> {
  const errors: Record<string, FormError> = {};
  if (blank(form.feeStructureId)) errors.feeStructureId = "required";
  date(form.periodDate, errors, "periodDate", true);
  if (!blank(form.dueAfterDays) && wholeNumber(form.dueAfterDays, 0, 365) === null) errors.dueAfterDays = "range";
  return done(errors, () => ({
    feeStructureId: form.feeStructureId,
    billingCycle: form.billingCycle,
    periodDate: form.periodDate,
    dryRun: mode.dryRun,
    ...(mode.dryRun ? {} : { dryRunId: mode.dryRunId }),
    ...(blank(form.dueAfterDays) ? {} : { dueAfterDays: Number(form.dueAfterDays.trim()) }),
  }));
}

/**
 * The period date a real run asks for, read from the billing key of its dry run (`MONTH|2026-12` gives the first of that
 * month). Terms, years and one-off keys carry ids, not dates: those give "" and the person picks a date in the period.
 */
export function periodDateFromKey(billingKey: string): string {
  const match = /^MONTH\|(\d{4}-\d{2})$/.exec(billingKey);
  return match ? `${match[1]}-01` : "";
}
