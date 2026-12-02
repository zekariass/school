import { describe, expect, it } from "vitest";
import {
  buildAssignment,
  buildBulk,
  buildDiscount,
  buildItem,
  buildPlan,
  buildRun,
  buildSchedule,
  buildScheduleUpdate,
  buildStructure,
  periodDateFromKey,
  planTotalBps,
  wholeNumber,
} from "./forms";

const CUR = "USD";
const errorsOf = (built: { ok: boolean; errors?: Record<string, string> }) => (built.ok ? {} : built.errors);

describe("wholeNumber", () => {
  it("takes digits within the range only", () => {
    expect(wholeNumber("14", 0, 365)).toBe(14);
    expect(wholeNumber(" 0 ", 0, 365)).toBe(0);
    expect(wholeNumber("366", 0, 365)).toBeNull();
    expect(wholeNumber("-1", 0, 365)).toBeNull();
    expect(wholeNumber("1.5", 0, 365)).toBeNull();
    expect(wholeNumber("", 0, 365)).toBeNull();
  });
});

describe("buildItem", () => {
  const form = { name: " Tuition ", amount: "1,250.50", category: "TUITION" as const, academicYearId: "", academicPeriodId: "" };

  it("sends whole minor units and leaves out the empty links", () => {
    expect(buildItem(form, CUR)).toEqual({ ok: true, body: { name: "Tuition", amountMinor: 125_050, category: "TUITION" } });
    expect(buildItem({ ...form, academicYearId: "y1", academicPeriodId: "p1" }, CUR)).toMatchObject({
      ok: true,
      body: { academicYearId: "y1", academicPeriodId: "p1" },
    });
  });

  it("names the wrong fields", () => {
    expect(errorsOf(buildItem({ ...form, name: " ", amount: "" }, CUR))).toEqual({ name: "required", amount: "required" });
    expect(errorsOf(buildItem({ ...form, amount: "twelve" }, CUR))).toEqual({ amount: "amount" });
  });
});

describe("buildPlan", () => {
  it("needs shares that add up to 100 percent", () => {
    const rows = [
      { dueOffsetDays: "0", percent: "50" },
      { dueOffsetDays: "30", percent: "25" },
      { dueOffsetDays: "60", percent: "25" },
    ];
    expect(planTotalBps(rows)).toBe(10_000);
    expect(buildPlan({ name: "Three parts", rows })).toEqual({
      ok: true,
      body: {
        name: "Three parts",
        installments: [
          { dueOffsetDays: 0, shareBps: 5000 },
          { dueOffsetDays: 30, shareBps: 2500 },
          { dueOffsetDays: 60, shareBps: 2500 },
        ],
      },
    });
    expect(errorsOf(buildPlan({ name: "x", rows: rows.slice(0, 2) }))).toEqual({ total: "sharesTotal" });
  });

  it("accepts thirds that the last row rounds", () => {
    const rows = [
      { dueOffsetDays: "0", percent: "33.33" },
      { dueOffsetDays: "30", percent: "33.33" },
      { dueOffsetDays: "60", percent: "33.34" },
    ];
    expect(buildPlan({ name: "Thirds", rows }).ok).toBe(true);
  });

  it("refuses no rows, more than twelve, and bad rows", () => {
    expect(errorsOf(buildPlan({ name: "x", rows: [] }))).toEqual({ rows: "required" });
    const many = Array.from({ length: 13 }, () => ({ dueOffsetDays: "0", percent: "1" }));
    expect(errorsOf(buildPlan({ name: "x", rows: many }))).toEqual({ rows: "tooMany" });
    expect(errorsOf(buildPlan({ name: "x", rows: [{ dueOffsetDays: "a", percent: "0" }] }))).toEqual({
      "rows.0.days": "number",
      "rows.0.percent": "percent",
    });
  });
});

describe("buildStructure", () => {
  const base = { name: "Grade 1 2026", academicYearId: "y1", gradeLevelId: "", campusId: "", items: [] };

  it("keeps the optional links out of the request when empty", () => {
    expect(buildStructure(base)).toEqual({ ok: true, body: { name: "Grade 1 2026", academicYearId: "y1", items: [] } });
    expect(
      buildStructure({ ...base, gradeLevelId: "g1", items: [{ feeItemId: "i1", billingCycle: "MONTHLY", optional: true }] }),
    ).toMatchObject({ ok: true, body: { gradeLevelId: "g1", items: [{ feeItemId: "i1", billingCycle: "MONTHLY", optional: true }] } });
  });

  it("refuses a missing year, an unpicked item and the same item twice", () => {
    expect(errorsOf(buildStructure({ ...base, name: "", academicYearId: "" }))).toEqual({ name: "required", academicYearId: "required" });
    expect(errorsOf(buildStructure({ ...base, items: [{ feeItemId: "", billingCycle: "ONCE", optional: false }] }))).toEqual({ "items.0": "pickOne" });
    const same = { feeItemId: "i1", billingCycle: "ONCE" as const, optional: false };
    expect(errorsOf(buildStructure({ ...base, items: [same, same] }))).toEqual({ items: "duplicate" });
  });
});

describe("buildSchedule", () => {
  const monthly = { feeStructureId: "s1", cycle: "MONTHLY" as const, dayOfMonth: "5", dueAfterDays: "14", startsOn: "2026-09-01", endsOn: "" };

  it("sends the day only for a monthly schedule", () => {
    expect(buildSchedule(monthly)).toEqual({
      ok: true,
      body: { feeStructureId: "s1", cycle: "MONTHLY", startsOn: "2026-09-01", dayOfMonth: 5, dueAfterDays: 14 },
    });
    const termly = buildSchedule({ ...monthly, cycle: "TERMLY", dayOfMonth: "" });
    expect(termly).toEqual({ ok: true, body: { feeStructureId: "s1", cycle: "TERMLY", startsOn: "2026-09-01", dueAfterDays: 14 } });
  });

  it("keeps the day within 1 to 28 and the end after the start", () => {
    expect(errorsOf(buildSchedule({ ...monthly, dayOfMonth: "29" }))).toEqual({ dayOfMonth: "range" });
    expect(errorsOf(buildSchedule({ ...monthly, dayOfMonth: "0" }))).toEqual({ dayOfMonth: "range" });
    expect(errorsOf(buildSchedule({ ...monthly, endsOn: "2026-08-31" }))).toEqual({ endsOn: "order" });
    expect(errorsOf(buildSchedule({ ...monthly, startsOn: "" }))).toEqual({ startsOn: "required" });
    expect(errorsOf(buildSchedule({ ...monthly, dueAfterDays: "400" }))).toEqual({ dueAfterDays: "range" });
  });

  it("builds an edit without the structure and cycle", () => {
    expect(buildScheduleUpdate(monthly)).toEqual({ ok: true, body: { startsOn: "2026-09-01", dayOfMonth: 5, dueAfterDays: 14 } });
  });
});

describe("buildAssignment and buildBulk", () => {
  it("needs a student and a structure and sends only what was chosen", () => {
    const form = { studentId: "st1", feeStructureId: "fs1", paymentPlanId: "", effectiveOn: "", optionalItemIds: [] };
    expect(buildAssignment(form)).toEqual({ ok: true, body: { studentId: "st1", feeStructureId: "fs1" } });
    expect(buildAssignment({ ...form, paymentPlanId: "p1", optionalItemIds: ["i1"] })).toMatchObject({
      body: { paymentPlanId: "p1", optionalItemIds: ["i1"] },
    });
    expect(errorsOf(buildAssignment({ ...form, studentId: "", feeStructureId: "" }))).toEqual({ studentId: "required", feeStructureId: "required" });
  });

  it("targets a grade or a class, never both", () => {
    const form = { feeStructureId: "fs1", target: "grade" as const, targetId: "g1", paymentPlanId: "", effectiveOn: "" };
    expect(buildBulk(form)).toEqual({ ok: true, body: { feeStructureId: "fs1", gradeLevelId: "g1" } });
    expect(buildBulk({ ...form, target: "class", targetId: "c1" })).toEqual({ ok: true, body: { feeStructureId: "fs1", classId: "c1" } });
    expect(errorsOf(buildBulk({ ...form, targetId: "" }))).toEqual({ targetId: "required" });
  });
});

describe("buildDiscount", () => {
  const base = {
    studentId: "st1",
    type: "PERCENT" as const,
    percent: "10",
    amount: "",
    feeItemId: "",
    reasonCode: "SIBLING" as const,
    validFrom: "2026-09-01",
    validTo: "",
  };

  it("sends basis points for a percentage and minor units for a fixed amount", () => {
    expect(buildDiscount(base, CUR)).toEqual({
      ok: true,
      body: { studentId: "st1", type: "PERCENT", reasonCode: "SIBLING", validFrom: "2026-09-01", valueBps: 1000 },
    });
    expect(buildDiscount({ ...base, type: "FIXED", amount: "25.50", feeItemId: "i1", validTo: "2027-06-30" }, CUR)).toEqual({
      ok: true,
      body: { studentId: "st1", type: "FIXED", reasonCode: "SIBLING", validFrom: "2026-09-01", amountMinor: 2550, feeItemId: "i1", validTo: "2027-06-30" },
    });
  });

  it("refuses zero, nonsense and an end before the start", () => {
    expect(errorsOf(buildDiscount({ ...base, percent: "0" }, CUR))).toEqual({ percent: "percent" });
    expect(errorsOf(buildDiscount({ ...base, percent: "101" }, CUR))).toEqual({ percent: "percent" });
    expect(errorsOf(buildDiscount({ ...base, type: "FIXED", amount: "0" }, CUR))).toEqual({ amount: "amount" });
    expect(errorsOf(buildDiscount({ ...base, validTo: "2026-08-01" }, CUR))).toEqual({ validTo: "order" });
  });
});

describe("buildRun", () => {
  const form = { feeStructureId: "fs1", billingCycle: "MONTHLY" as const, periodDate: "2026-12-01", dueAfterDays: "" };

  it("is a dry run first, then a real run that names the dry run", () => {
    expect(buildRun(form, { dryRun: true })).toEqual({
      ok: true,
      body: { feeStructureId: "fs1", billingCycle: "MONTHLY", periodDate: "2026-12-01", dryRun: true },
    });
    expect(buildRun({ ...form, dueAfterDays: "10" }, { dryRun: false, dryRunId: "dr1" })).toEqual({
      ok: true,
      body: { feeStructureId: "fs1", billingCycle: "MONTHLY", periodDate: "2026-12-01", dryRun: false, dryRunId: "dr1", dueAfterDays: 10 },
    });
    expect(errorsOf(buildRun({ ...form, periodDate: "" }, { dryRun: true }))).toEqual({ periodDate: "required" });
  });

  it("reads the month of a monthly billing key", () => {
    expect(periodDateFromKey("MONTH|2026-12")).toBe("2026-12-01");
    expect(periodDateFromKey("TERM|3f2c")).toBe("");
    expect(periodDateFromKey("")).toBe("");
  });
});
