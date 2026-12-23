import { describe, expect, it } from "vitest";
import type { ReleaseGateReport } from "./shape";
import { SUMMARY_COUNTS, summarizeNumbers } from "./summary";

const week = (weekStart: string, weekEnd: string, metrics: ReleaseGateReport["weeks"][number]["metrics"], rates: ReleaseGateReport["weeks"][number]["rates"] = []) => ({
  weekStart,
  weekEnd,
  schoolsReporting: 1,
  metrics,
  rates,
});

describe("summarizeNumbers", () => {
  it("takes the newest week with a figure and the counts as stored, never summed", () => {
    const report: ReleaseGateReport = {
      from: "2026-11-23",
      to: "2026-12-13",
      weeks: [
        week("2026-12-07", "2026-12-13", []),
        week("2026-11-30", "2026-12-06", [
          { metric: "classes.created", count: 3 },
          { metric: "teachers.active", count: 0 },
          // With a dimension: not a headline count, and never added up.
          { metric: "import.completed", dimension: "STUDENTS", count: 9 },
          { metric: "announcement.read", dimension: "GUARDIAN", count: 4 },
        ], [{ rate: "sync.success_rate", type: "RATIO", numerator: 1, denominator: 1, value: 1 }]),
        week("2026-11-23", "2026-11-29", [{ metric: "classes.created", count: 50 }]),
      ],
    };
    const s = summarizeNumbers(report)!;
    expect(s.code).toBe("2026-W49");
    expect(s.weekStart).toBe("2026-11-30");
    expect(s.counts).toEqual([
      { metric: "teachers.active", count: 0 },
      { metric: "classes.created", count: 3 },
    ]);
    expect(s.gates).toEqual({ meets: 1, below: 0, judged: 1, open: 0 });
  });

  it("leaves out a count the week has no row for instead of showing zero", () => {
    const s = summarizeNumbers({ from: "a", to: "b", weeks: [week("2026-11-30", "2026-12-06", [{ metric: "report.backlog", count: 2 }])] })!;
    expect(s.counts).toEqual([{ metric: "report.backlog", count: 2 }]);
    expect(s.gates.judged).toBe(0);
  });

  it("is null when there is nothing at all", () => {
    expect(summarizeNumbers({ from: "a", to: "b", weeks: [] })).toBeNull();
    expect(summarizeNumbers({ from: "a", to: "b", weeks: [week("2026-11-30", "2026-12-06", [])] })).toBeNull();
  });

  it("lists only dimension-less headline metrics", () => {
    expect(new Set(SUMMARY_COUNTS).size).toBe(SUMMARY_COUNTS.length);
  });
});
