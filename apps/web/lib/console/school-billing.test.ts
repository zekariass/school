import { describe, expect, it } from "vitest";
import { buildTiers, parsePercent, parseSchoolId, percentText, scheduleStart, schoolPlans, tierRange, tierStarts, type TierRow } from "./school-billing";

const row = (max: string, amount = "", discount = ""): TierRow => ({ max, amount, discount });

describe("school plan prices in the console", () => {
  it("lists only the school plans sold by the year", () => {
    expect(
      schoolPlans([
        { code: "A", audience: "SCHOOL", name: "A", billingPeriod: "YEARLY", active: true },
        { code: "FREE", audience: "SCHOOL", name: "Free", active: true },
        { code: "T", audience: "TUTOR", name: "T", billingPeriod: "MONTHLY", active: true },
      ]).map((p) => p.code),
    ).toEqual(["A"]);
  });

  it("parses percentages into basis points from the digits", () => {
    expect(parsePercent("15")).toBe(1500);
    expect(parsePercent("12.5")).toBe(1250);
    expect(parsePercent("12,5")).toBe(1250);
    expect(parsePercent("0.01")).toBe(1);
    expect(parsePercent("100")).toBe(10_000);
    expect(parsePercent("100.01")).toBeNull();
    expect(parsePercent("1.234")).toBeNull();
    expect(parsePercent("-5")).toBeNull();
    expect(parsePercent("abc")).toBeNull();
    expect(percentText(1250)).toBe("12.5");
    expect(percentText(1505)).toBe("15.05");
  });

  it("computes where each row starts and builds contiguous tiers ending open", () => {
    const rows = [row("100", "500.00"), row("500", "1500", "5"), row("", "4000", "10")];
    expect(tierStarts(rows)).toEqual([0, 101, 501]);
    const built = buildTiers("BAND", rows, "XXX", 2);
    expect(built).toEqual({
      tiers: [
        { minStudents: 0, maxStudents: 100, amountMinor: 50_000, discountBasisPoints: 0 },
        { minStudents: 101, maxStudents: 500, amountMinor: 150_000, discountBasisPoints: 500 },
        { minStudents: 501, amountMinor: 400_000, discountBasisPoints: 1000 },
      ],
    });
    // per student: no amounts on the tiers
    expect(buildTiers("PER_STUDENT", [row("200"), row("", "", "10")], "XXX", 2)).toEqual({
      tiers: [
        { minStudents: 0, maxStudents: 200, discountBasisPoints: 0 },
        { minStudents: 201, discountBasisPoints: 1000 },
      ],
    });
    expect(buildTiers("FLAT", rows, "XXX", 2)).toEqual({ tiers: [] });
  });

  it("names the first problem of the rows", () => {
    expect(buildTiers("BAND", [], "XXX", 2)).toEqual({ problem: "empty", row: 0 });
    expect(buildTiers("BAND", [row("x", "1"), row("", "1")], "XXX", 2)).toEqual({ problem: "maxInvalid", row: 0 });
    expect(buildTiers("BAND", [row("10", "1"), row("5", "1"), row("", "1")], "XXX", 2)).toEqual({ problem: "maxNotAfter", row: 1 });
    expect(buildTiers("BAND", [row("10", "abc"), row("", "1")], "XXX", 2)).toEqual({ problem: "amountInvalid", row: 0 });
    expect(buildTiers("BAND", [row("", "1", "101")], "XXX", 2)).toEqual({ problem: "discountInvalid", row: 0 });
    expect(buildTiers("BAND", Array.from({ length: 21 }, () => row("1", "1")), "XXX", 2)).toEqual({ problem: "tooMany", row: 20 });
  });

  it("reads a typed start in the given zone, never the browser's, and refuses the past", () => {
    const now = new Date("2026-12-17T10:00:00Z");
    // blank: now (the API's default)
    expect(scheduleStart("", "Pacific/Auckland", now)).toEqual({ ok: true });
    expect(scheduleStart("  ", "UTC", now)).toEqual({ ok: true });
    // the same wall-clock time is a different instant in different zones
    expect(scheduleStart("2027-01-01T09:00", "UTC", now)).toEqual({ ok: true, effectiveFrom: "2027-01-01T09:00:00.000Z" });
    expect(scheduleStart("2027-01-01T09:00", "Asia/Tokyo", now)).toEqual({ ok: true, effectiveFrom: "2027-01-01T00:00:00.000Z" });
    expect(scheduleStart("2027-01-01T09:00", "America/New_York", now)).toEqual({ ok: true, effectiveFrom: "2027-01-01T14:00:00.000Z" });
    // a past time and a time that is not a time
    expect(scheduleStart("2026-12-01T09:00", "UTC", now)).toEqual({ ok: false, problem: "effectivePast" });
    expect(scheduleStart("tomorrow", "UTC", now)).toEqual({ ok: false, problem: "effectiveInvalid" });
    expect(scheduleStart("2027-02-30T09:00", "UTC", now)).toEqual({ ok: false, problem: "effectiveInvalid" });
    // a minute of grace for a start typed as "now"
    expect(scheduleStart("2026-12-17T09:59", "UTC", now)).toEqual({ ok: true, effectiveFrom: "2026-12-17T09:59:00.000Z" });
  });

  it("shows ranges and accepts only a school id, never a name", () => {
    expect(tierRange({ minStudents: 0, maxStudents: 100 })).toBe("0–100");
    expect(tierRange({ minStudents: 501, maxStudents: null })).toBe("501+");
    expect(parseSchoolId(" 01A27F06-8A5F-72B8-BE8C-E07924E7F20A ")).toBe("01a27f06-8a5f-72b8-be8c-e07924e7f20a");
    expect(parseSchoolId("Sunrise Academy")).toBeNull();
  });
});
