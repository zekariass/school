import { describe, expect, it } from "vitest";
import { navItems, schoolAccess, type MeLike } from "@/lib/school/access";
import { activeFeesTab, canAssignFeeRoles, canManageFees, canReadFees, canRecordPayments, canVerifyPayments, canVoidPayments, feesTabs } from "./access";

const as = (...permissions: string[]) => new Set(permissions);
const me = (...permissions: string[]): MeLike => ({ scopes: [{ scope: { type: "SCHOOL" }, schoolSlug: "sunrise", permissions }] });

describe("fee permissions", () => {
  it("reads, manages and hands out roles only with their own permission", () => {
    expect(canReadFees(as("school.fees.read"))).toBe(true);
    expect(canReadFees(as("school.fees.manage"))).toBe(false);
    expect(canManageFees(as("school.fees.read"))).toBe(false);
    expect(canManageFees(as("school.fees.manage"))).toBe(true);
    expect(canAssignFeeRoles(as("school.fees.manage"))).toBe(false);
    expect(canAssignFeeRoles(as("school.staff.manage"))).toBe(true);
  });
});

describe("the money permissions", () => {
  it("keeps recording, verifying and voiding apart", () => {
    const bursar = as("school.fees.read", "school.fees.record");
    expect([canRecordPayments(bursar), canVerifyPayments(bursar), canVoidPayments(bursar)]).toEqual([true, false, false]);
    expect(canVerifyPayments(as("school.fees.verify"))).toBe(true);
    expect(canVoidPayments(as("school.fees.void"))).toBe(true);
    expect(canRecordPayments(as("school.fees.read", "school.fees.manage"))).toBe(false);
  });
});

describe("the fees tabs", () => {
  it("shows the finance tabs to readers and the roles tab to the staff permission", () => {
    expect(feesTabs(as("school.fees.read"))).toEqual(["invoices", "payments", "cash", "receipts", "credit", "runs", "schedules", "structures", "assignments", "discounts", "items", "plans"]);
    expect(feesTabs(as("school.fees.read", "school.staff.manage"))).toContain("roles");
    expect(feesTabs(as("school.staff.manage"))).toEqual(["roles"]);
    expect(feesTabs(as())).toEqual([]);
  });

  it("shows the reports only with the report permission, also without any other fee permission", () => {
    expect(feesTabs(as("school.fees.read", "school.fees.report"))).toContain("reports");
    expect(feesTabs(as("school.fees.read", "school.fees.record"))).not.toContain("reports");
    expect(feesTabs(as("school.fees.report"))).toEqual(["reports"]);
    expect(activeFeesTab("/s/sunrise/fees/reports/students/abc", "/s/sunrise/fees")).toBe("reports");
  });

  it("shows school payouts (D46) only to fee managers and only once the API said they are on", () => {
    expect(feesTabs(as("school.fees.read", "school.fees.manage"))).not.toContain("payouts");
    expect(feesTabs(as("school.fees.read", "school.fees.manage"), { payoutsOn: true })).toContain("payouts");
    expect(feesTabs(as("school.fees.read"), { payoutsOn: true })).not.toContain("payouts");
    expect(activeFeesTab("/s/sunrise/fees/payouts/abc", "/s/sunrise/fees")).toBe("payouts");
  });

  it("lists Fees for a campus administrator who only has the reports", () => {
    const campus: MeLike = { scopes: [{ scope: { type: "CAMPUS" }, schoolSlug: "sunrise", permissions: ["school.fees.report"] }] };
    expect(navItems(schoolAccess(campus, "sunrise"))).toContain("fees");
    expect(navItems(schoolAccess(campus, "moon"))).not.toContain("fees");
  });

  it("knows which tab a page belongs to", () => {
    const base = "/s/sunrise/fees";
    expect(activeFeesTab(base, base)).toBe("invoices");
    expect(activeFeesTab(`${base}/invoices/abc`, base)).toBe("invoices");
    expect(activeFeesTab(`${base}/students/abc`, base)).toBe("invoices");
    expect(activeFeesTab(`${base}/runs/abc`, base)).toBe("runs");
    expect(activeFeesTab(`${base}/payments/new`, base)).toBe("payments");
    expect(activeFeesTab(`${base}/receipts/abc`, base)).toBe("receipts");
    expect(activeFeesTab(`${base}/plans`, base)).toBe("plans");
    expect(activeFeesTab(`${base}/roles`, base)).toBe("roles");
  });
});

describe("the workspace menu", () => {
  it("lists Fees only for holders of school.fees.read", () => {
    expect(navItems(schoolAccess(me("school.fees.read"), "sunrise"))).toEqual(["dashboard", "fees"]);
    expect(navItems(schoolAccess(me("school.fees.manage"), "sunrise"))).not.toContain("fees");
    expect(navItems(schoolAccess(me("school.fees.read"), "moon"))).not.toContain("fees");
  });

  it("never shows it to a teacher", () => {
    const teacher: MeLike = { scopes: [], memberships: [{ type: "TEACHER", schoolSlug: "sunrise" }] };
    expect(navItems(schoolAccess(teacher, "sunrise"))).not.toContain("fees");
  });
});
