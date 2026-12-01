import { describe, expect, it } from "vitest";
import { csvFileName, isIsoDate, isValidRange, reportQuery, summarizeReport, sumPoints } from "./report";

describe("reportQuery", () => {
  it("leaves out empty filters", () => {
    expect(reportQuery({ classId: "", categoryId: undefined, from: "", to: "" })).toEqual({});
  });

  it("keeps the chosen filters and drops malformed dates", () => {
    expect(reportQuery({ classId: "c1", categoryId: "k", from: "2026-09-01", to: "2026-13-45" })).toEqual({
      classId: "c1",
      categoryId: "k",
      from: "2026-09-01",
    });
  });
});

describe("range", () => {
  it("accepts open and ordered ranges", () => {
    expect(isValidRange(undefined, undefined)).toBe(true);
    expect(isValidRange("2026-09-01", undefined)).toBe(true);
    expect(isValidRange("2026-09-01", "2026-09-01")).toBe(true);
    expect(isValidRange("2026-09-01", "2026-10-01")).toBe(true);
  });

  it("rejects reversed and malformed ranges", () => {
    expect(isValidRange("2026-10-01", "2026-09-01")).toBe(false);
    expect(isValidRange("yesterday", undefined)).toBe(false);
    expect(isIsoDate("2026-02-30")).toBe(false);
  });
});

describe("csvFileName and sum", () => {
  it("names the file after the range", () => {
    expect(csvFileName({})).toBe("points-report.csv");
    expect(csvFileName({ from: "2026-09-01", to: "2026-09-30" })).toBe("points-report-2026-09-01_2026-09-30.csv");
  });

  it("sums net points", () => {
    expect(sumPoints([{ points: 3 }, { points: -1 }, {}])).toBe(2);
  });
});

describe("summarizeReport", () => {
  const row = (studentId: string, categoryId: string, categoryName: string, points: number, awards: number) => ({ studentId, categoryId, categoryName, points, awards });

  it("sums points and awards, counts students once and names the top skill", () => {
    const s = summarizeReport([row("a", "c1", "Kind words", 3, 3), row("a", "c2", "Team spirit", 1, 1), row("b", "c1", "Kind words", 2, 2)]);
    expect(s).toEqual({ points: 6, awards: 6, students: 2, topSkill: { name: "Kind words", points: 5 } });
  });

  it("has no top skill when nothing scored and is all zero for no rows", () => {
    expect(summarizeReport([])).toEqual({ points: 0, awards: 0, students: 0, topSkill: null });
    expect(summarizeReport([row("a", "c1", "Never giving up", -2, 1)]).topSkill).toBeNull();
  });

  it("breaks a tie by name so the card does not jump between loads", () => {
    const s = summarizeReport([row("a", "c2", "Zeal", 2, 1), row("a", "c1", "Ambition", 2, 1)]);
    expect(s.topSkill?.name).toBe("Ambition");
  });
});
