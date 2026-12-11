import { describe, expect, it } from "vitest";
import {
  activeMarketplacePage,
  canOpenMarketplace,
  canOpenPage,
  codeFilter,
  defaultReportRange,
  marketplaceTabs,
  noteFits,
  parseExtendDays,
  relatedPages,
  reportRangeProblem,
  runActions,
  tutorIdFilter,
} from "./marketplace-access";
import { P } from "./permissions";

const ids = (permissions: string[]) => marketplaceTabs(new Set(permissions)).map((tab) => tab.id);

describe("which marketplace pages a person sees", () => {
  it("shows nothing without operations or finance, whatever else is held", () => {
    expect(ids([P.settingsManage, P.billingManage, P.auditRead])).toEqual([]);
    expect(canOpenMarketplace(new Set([P.settingsManage]))).toBe(false);
  });

  it("gives operations the runs and the classes, and finance the payouts and the report", () => {
    expect(ids([P.tutoringManage])).toEqual(["overview", "subscriptions", "classes"]);
    expect(ids([P.tutoringFinance])).toEqual(["overview", "subscriptions", "payouts", "reports"]);
  });

  it("opens the settings only with the platform settings permission (the settings API asks for it)", () => {
    expect(ids([P.tutoringFinance, P.settingsManage])).toContain("settings");
    expect(ids([P.tutoringManage])).not.toContain("settings");
    expect(canOpenPage(new Set([P.tutoringManage, P.settingsManage]), "settings")).toBe(true);
    expect(canOpenPage(new Set([P.tutoringManage]), "payouts")).toBe(false);
  });

  it("lights the page a path belongs to, the history of a tutor under the listing runs", () => {
    expect(activeMarketplacePage("/platform/marketplace")).toBe("overview");
    expect(activeMarketplacePage("/platform/marketplace/payouts")).toBe("payouts");
    expect(activeMarketplacePage("/platform/marketplace/subscriptions/0195f3a0-1b2c-7d3e-8f40-5a6b7c8d9e0f")).toBe("subscriptions");
    expect(activeMarketplacePage("/platform/billing")).toBeNull();
  });

  it("links to the related pages only with their own permission", () => {
    expect(relatedPages(new Set([P.tutoringManage])).map((p) => p.id)).toEqual(["bookings"]);
    expect(relatedPages(new Set([P.tutoringFinance, P.billingManage])).map((p) => p.id)).toEqual(["bookings", "refunds", "prices"]);
  });
});

describe("the acts on a listing run", () => {
  it("extends and suspends a live run and reinstates a suspended one, for operations only", () => {
    for (const status of ["TRIALING", "ACTIVE", "PAST_DUE"] as const) expect(runActions(status, true)).toEqual({ extend: true, suspend: true, reinstate: false });
    expect(runActions("SUSPENDED", true)).toEqual({ extend: false, suspend: false, reinstate: true });
    for (const status of ["EXPIRED", "CANCELLED", undefined] as const) expect(runActions(status, true)).toEqual({ extend: false, suspend: false, reinstate: false });
    expect(runActions("ACTIVE", false)).toEqual({ extend: false, suspend: false, reinstate: false });
  });

  it("takes whole days within the API's bounds", () => {
    expect(parseExtendDays("1")).toBe(1);
    expect(parseExtendDays(" 366 ")).toBe(366);
    for (const text of ["0", "367", "1.5", "-3", "", "ten"]) expect(parseExtendDays(text)).toBeNull();
  });

  it("counts a note's characters, not its UTF-16 units", () => {
    expect(noteFits("ሀ".repeat(500))).toBe(true);
    expect(noteFits("😀".repeat(500))).toBe(true);
    expect(noteFits("a".repeat(501))).toBe(false);
  });
});

describe("filters", () => {
  it("takes a tutor id only as a UUID", () => {
    expect(tutorIdFilter("")).toBe("");
    expect(tutorIdFilter(" 0195F3A0-1B2C-7D3E-8F40-5A6B7C8D9E0F ")).toBe("0195f3a0-1b2c-7d3e-8f40-5a6b7c8d9e0f");
    expect(tutorIdFilter("Abebe")).toBeNull();
  });

  it("takes codes of the right length, upper-cased", () => {
    expect(codeFilter("kes", 3)).toBe("KES");
    expect(codeFilter("", 3)).toBe("");
    expect(codeFilter("KE", 3)).toBeNull();
    expect(codeFilter("k1", 2)).toBeNull();
  });
});

describe("report dates", () => {
  it("defaults to the 30 days that end today", () => {
    expect(defaultReportRange("2026-12-11")).toEqual({ from: "2026-11-12", to: "2026-12-11" });
    expect(defaultReportRange("2026-03-01")).toEqual({ from: "2026-01-31", to: "2026-03-01" });
  });

  it("accepts at most 366 days, first day not after the last", () => {
    expect(reportRangeProblem("2026-01-01", "2026-01-01")).toBeNull();
    expect(reportRangeProblem("2025-01-01", "2026-01-01")).toBeNull();
    expect(reportRangeProblem("2024-12-31", "2026-01-01")).toBe("tooLong");
    expect(reportRangeProblem("2026-02-01", "2026-01-01")).toBe("order");
    expect(reportRangeProblem("", "2026-01-01")).toBe("invalid");
    expect(reportRangeProblem("2026-02-30", "2026-03-01")).toBe("invalid");
  });
});
