import { messages } from "@school/i18n";
import { describe, expect, it } from "vitest";
import { KNOWN_DIMENSIONS, METRICS, RATES, nameKey, shapeReport, type ReleaseGateReport } from "./shape";

const report: ReleaseGateReport = {
  from: "2026-11-23",
  to: "2026-12-06",
  weeks: [
    {
      weekStart: "2026-11-30",
      weekEnd: "2026-12-06",
      schoolsReporting: 3,
      metrics: [
        { metric: "import.completed", dimension: "STUDENTS", count: 2 },
        { metric: "classes.created", count: 5 },
        { metric: "attendance.completion_seconds", count: 4, sum: 600 },
        { metric: "mystery.metric", count: 1 },
      ],
      rates: [
        { rate: "sync.success_rate", type: "RATIO", numerator: 9, denominator: 10, value: 0.9 },
        { rate: "attendance.mean_completion_seconds", type: "MEAN_SECONDS", numerator: 600, denominator: 4, value: 150 },
        { rate: "teachers.weekly_active_rate", type: "RATIO", numerator: 0, denominator: 0 },
      ],
    },
    {
      weekStart: "2026-11-23",
      weekEnd: "2026-11-29",
      schoolsReporting: 2,
      metrics: [
        { metric: "classes.created", count: 1 },
        { metric: "import.completed", dimension: "TEACHERS", count: 1 },
      ],
      rates: [{ rate: "sync.success_rate", type: "RATIO", numerator: 1, denominator: 1, value: 1 }],
    },
  ],
};

describe("shapeReport", () => {
  const shaped = shapeReport(report);

  it("puts the weeks oldest first with their ISO week code", () => {
    expect(shaped.weeks.map((w) => [w.code, w.weekStart, w.schoolsReporting])).toEqual([
      ["2026-W48", "2026-11-23", 2],
      ["2026-W49", "2026-11-30", 3],
    ]);
  });

  it("orders rates as the catalogue does and leaves the API's values alone", () => {
    expect(shaped.rates.map((r) => r.rate)).toEqual([
      "teachers.weekly_active_rate",
      "attendance.mean_completion_seconds",
      "sync.success_rate",
    ]);
    const sync = shaped.rates[2]!;
    expect(sync.cells).toEqual([
      { value: 1, numerator: 1, denominator: 1 },
      { value: 0.9, numerator: 9, denominator: 10 },
    ]);
    // A rate without a value (zero denominator) stays without one: nothing is derived here.
    expect(shaped.rates[0]!.cells).toEqual([null, { value: undefined, numerator: 0, denominator: 0 }]);
    expect(shaped.rates[1]!.type).toBe("MEAN_SECONDS");
  });

  it("groups figures by area, one row per metric and dimension, unknown ones last", () => {
    expect(shaped.areas.map((a) => a.area)).toEqual(["adoption", "classroom", "other"]);
    const adoption = shaped.areas[0]!.rows;
    expect(adoption.map((r) => [r.metric, r.dimension])).toEqual([
      ["classes.created", ""],
      ["import.completed", "STUDENTS"],
      ["import.completed", "TEACHERS"],
    ]);
    expect(adoption[0]!.cells).toEqual([
      { count: 1, sum: undefined },
      { count: 5, sum: undefined },
    ]);
    // A week with no row for a dimension is a missing cell, not a zero.
    expect(adoption[1]!.cells).toEqual([null, { count: 2, sum: undefined }]);
    const attendance = shaped.areas[1]!.rows[0]!;
    expect(attendance.hasSum).toBe(true);
    expect(attendance.cells[1]).toEqual({ count: 4, sum: 600 });
    expect(shaped.areas[2]!.rows[0]!.metric).toBe("mystery.metric");
  });

  it("is empty for a report with no figures", () => {
    const none = shapeReport({
      from: "2026-11-23",
      to: "2026-11-29",
      weeks: [{ weekStart: "2026-11-23", weekEnd: "2026-11-29", schoolsReporting: 0, metrics: [], rates: [] }],
    });
    expect(none.empty).toBe(true);
    expect(none.weeks).toHaveLength(1);
    expect(shapeReport({ from: "2026-11-23", to: "2026-11-29", weeks: [] }).empty).toBe(true);
  });

  it("makes message keys without dots, and lists every metric once", () => {
    expect(nameKey("sync.operations.applied")).toBe("sync_operations_applied");
    expect(new Set(METRICS.map((m) => m.name)).size).toBe(METRICS.length);
    expect(new Set(RATES).size).toBe(RATES.length);
  });
});

describe("the message catalogs", () => {
  for (const locale of ["en", "am"] as const) {
    const analytics = messages[locale].analytics as unknown as {
      metric: Record<string, string>;
      rate: Record<string, string>;
      dimension: Record<string, string>;
    };

    it(`name every metric, rate and known dimension in ${locale}`, () => {
      for (const m of METRICS) expect(analytics.metric[nameKey(m.name)], m.name).toBeTruthy();
      for (const r of RATES) expect(analytics.rate[nameKey(r)], r).toBeTruthy();
      for (const d of KNOWN_DIMENSIONS) expect(analytics.dimension[d], d).toBeTruthy();
    });
  }
});
