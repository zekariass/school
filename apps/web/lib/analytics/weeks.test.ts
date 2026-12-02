import { describe, expect, it } from "vitest";
import {
  MAX_WEEKS,
  addWeeks,
  apiQuery,
  apiRange,
  filtersToQuery,
  isWeekCode,
  parseFilters,
  rangeProblem,
  recentWeeks,
  weekEnd,
  weekOfDate,
  weekSpan,
  weekStart,
  weeksInYear,
} from "./weeks";

const params = (query: string) => new URLSearchParams(query);

describe("ISO weeks", () => {
  it("names the week of a date", () => {
    expect(weekOfDate("2026-12-02")).toBe("2026-W49");
    expect(weekOfDate("2026-11-30")).toBe("2026-W49");
    expect(weekOfDate("2026-12-06")).toBe("2026-W49");
    expect(weekOfDate("2026-12-07")).toBe("2026-W50");
  });

  it("puts the days around New Year in the right ISO year", () => {
    // 1 Jan 2027 is a Friday: week 53 of 2026.
    expect(weekOfDate("2027-01-01")).toBe("2026-W53");
    expect(weekOfDate("2027-01-04")).toBe("2027-W01");
    // 29 Dec 2025 is a Monday: week 1 of 2026.
    expect(weekOfDate("2025-12-29")).toBe("2026-W01");
    expect(weekOfDate("2024-12-30")).toBe("2025-W01");
    expect(weekOfDate("2021-01-03")).toBe("2020-W53");
  });

  it("knows which years have 53 weeks", () => {
    expect(weeksInYear(2026)).toBe(53);
    expect(weeksInYear(2025)).toBe(52);
    expect(weeksInYear(2020)).toBe(53);
    expect(isWeekCode("2026-W53")).toBe(true);
    expect(isWeekCode("2025-W53")).toBe(false);
    expect(isWeekCode("2026-W00")).toBe(false);
    expect(isWeekCode("2026-49")).toBe(false);
    expect(isWeekCode("2026-w49")).toBe(false);
    expect(isWeekCode(null)).toBe(false);
  });

  it("gives the Monday and Sunday of a week", () => {
    expect(weekStart("2026-W49")).toBe("2026-11-30");
    expect(weekEnd("2026-W49")).toBe("2026-12-06");
    expect(weekStart("2026-W01")).toBe("2025-12-29");
    expect(weekEnd("2026-W53")).toBe("2027-01-03");
  });

  it("moves across year ends", () => {
    expect(addWeeks("2026-W49", 4)).toBe("2026-W53");
    expect(addWeeks("2026-W53", 1)).toBe("2027-W01");
    expect(addWeeks("2027-W01", -1)).toBe("2026-W53");
    expect(addWeeks("2026-W49", -49)).toBe("2025-W52");
  });

  it("counts the weeks of a range, both ends included", () => {
    expect(weekSpan("2026-W49", "2026-W49")).toBe(1);
    expect(weekSpan("2026-W42", "2026-W49")).toBe(8);
    expect(weekSpan("2026-W52", "2027-W02")).toBe(4);
    expect(weekSpan("2026-W49", "2026-W48")).toBe(0);
  });

  it("lists the recent weeks, newest first", () => {
    expect(recentWeeks("2026-12-02", 3)).toEqual(["2026-W49", "2026-W48", "2026-W47"]);
    expect(recentWeeks("2027-01-05", 3)).toEqual(["2027-W01", "2026-W53", "2026-W52"]);
  });
});

describe("the range", () => {
  it("allows at most 26 weeks and only forwards", () => {
    expect(rangeProblem("2026-W24", "2026-W49")).toBeNull();
    expect(MAX_WEEKS).toBe(26);
    expect(rangeProblem("2026-W23", "2026-W49")).toBe("tooLong");
    expect(rangeProblem("2026-W49", "2026-W48")).toBe("order");
    expect(rangeProblem("2026-W49", "2026-W49")).toBeNull();
  });

  it("widens to whole weeks for the API", () => {
    expect(apiRange("2026-W42", "2026-W49")).toEqual({ from: "2026-10-12", to: "2026-12-06" });
  });
});

describe("the address", () => {
  it("reads a school and a range", () => {
    const school = "A1B2C3D4-E5F6-4789-8ABC-DEF012345678";
    expect(parseFilters(params(`school=${school}&from=2026-W40&to=2026-W49`))).toEqual({
      schoolId: school.toLowerCase(),
      from: "2026-W40",
      to: "2026-W49",
    });
  });

  it("drops anything malformed or half a range", () => {
    expect(parseFilters(params("school=not-an-id&from=2026-W40"))).toEqual({});
    expect(parseFilters(params("from=2026-W49&to=2026-W40"))).toEqual({});
    expect(parseFilters(params("from=2025-W01&to=2026-W49"))).toEqual({});
    expect(parseFilters(params("from=2026-W99&to=2026-W100"))).toEqual({});
    expect(parseFilters(params("from=<script>&to=x"))).toEqual({});
  });

  it("writes a stable query string and the API's query", () => {
    const filters = { schoolId: "a1b2c3d4-e5f6-4789-8abc-def012345678", from: "2026-W40", to: "2026-W49" };
    expect(filtersToQuery(filters)).toBe("school=a1b2c3d4-e5f6-4789-8abc-def012345678&from=2026-W40&to=2026-W49");
    expect(filtersToQuery({})).toBe("");
    expect(filtersToQuery({ from: "2026-W40" })).toBe("");
    expect(apiQuery(filters)).toEqual({ schoolId: filters.schoolId, from: "2026-09-28", to: "2026-12-06" });
    expect(apiQuery({})).toEqual({});
  });
});
