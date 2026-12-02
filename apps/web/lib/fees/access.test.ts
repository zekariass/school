import { describe, expect, it } from "vitest";
import { navItems, schoolAccess, type MeLike } from "@/lib/school/access";
import { activeFeesTab, canAssignFeeRoles, canManageFees, canReadFees, feesTabs } from "./access";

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

describe("the fees tabs", () => {
  it("shows the finance tabs to readers and the roles tab to the staff permission", () => {
    expect(feesTabs(as("school.fees.read"))).toEqual(["invoices", "runs", "schedules", "structures", "assignments", "discounts", "items", "plans"]);
    expect(feesTabs(as("school.fees.read", "school.staff.manage"))).toContain("roles");
    expect(feesTabs(as("school.staff.manage"))).toEqual(["roles"]);
    expect(feesTabs(as())).toEqual([]);
  });

  it("knows which tab a page belongs to", () => {
    const base = "/s/sunrise/fees";
    expect(activeFeesTab(base, base)).toBe("invoices");
    expect(activeFeesTab(`${base}/invoices/abc`, base)).toBe("invoices");
    expect(activeFeesTab(`${base}/students/abc`, base)).toBe("invoices");
    expect(activeFeesTab(`${base}/runs/abc`, base)).toBe("runs");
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
