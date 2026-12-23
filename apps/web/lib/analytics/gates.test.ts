import { describe, expect, it } from "vitest";
import { GATE_TARGETS, buildGateCards, gateStatus, tallyGates, targetFor } from "./gates";
import { RATES, shapeReport, type ReleaseGateReport } from "./shape";

const atLeast = { rate: "sync.success_rate", direction: "atLeast", threshold: 0.95 } as const;
const atMost = { rate: "attendance.mean_completion_seconds", direction: "atMost", threshold: 120 } as const;

describe("gateStatus", () => {
  it("is inclusive at the threshold in both directions", () => {
    expect(gateStatus(atLeast, 0.95)).toBe("meets");
    expect(gateStatus(atLeast, 0.9499)).toBe("below");
    expect(gateStatus(atMost, 120)).toBe("meets");
    expect(gateStatus(atMost, 121)).toBe("below");
  });

  it("never judges a rate with no value, and a zero is a real value", () => {
    expect(gateStatus(atLeast, undefined)).toBe("none");
    expect(gateStatus(atLeast, null)).toBe("none");
    expect(gateStatus(atLeast, Number.NaN)).toBe("none");
    expect(gateStatus(atLeast, 0)).toBe("below");
    expect(gateStatus(atMost, 0)).toBe("meets");
  });

  it("says a rate without a target is untargeted, not passed", () => {
    expect(gateStatus(undefined, 0.5)).toBe("untargeted");
    expect(gateStatus(undefined, undefined)).toBe("none");
  });
});

describe("the targets", () => {
  it("cover every rate the API computes, once, in a sensible range", () => {
    expect(GATE_TARGETS.map((t) => t.rate).sort()).toEqual([...RATES].sort());
    for (const t of GATE_TARGETS) {
      expect(targetFor(t.rate)).toBe(t);
      if (t.direction === "atLeast") expect(t.threshold).toBeGreaterThan(0);
      expect(t.threshold).toBeGreaterThan(0);
    }
    // Ratios are fractions; only the two mean-seconds rates are upper bounds.
    expect(GATE_TARGETS.filter((t) => t.direction === "atMost").map((t) => t.rate).sort()).toEqual([
      "attendance.mean_completion_seconds",
      "report.mean_first_response_seconds",
    ]);
    for (const t of GATE_TARGETS.filter((x) => x.direction === "atLeast")) expect(t.threshold).toBeLessThanOrEqual(1);
  });

  it("has no target for a rate this app does not know", () => {
    expect(targetFor("future.rate")).toBeUndefined();
  });
});

const report: ReleaseGateReport = {
  from: "2026-11-16",
  to: "2026-12-06",
  weeks: [
    {
      weekStart: "2026-11-16",
      weekEnd: "2026-11-22",
      schoolsReporting: 1,
      metrics: [],
      rates: [
        { rate: "sync.success_rate", type: "RATIO", numerator: 8, denominator: 10, value: 0.8 },
        { rate: "import.success_rate", type: "RATIO", numerator: 0, denominator: 0 },
      ],
    },
    {
      weekStart: "2026-11-23",
      weekEnd: "2026-11-29",
      schoolsReporting: 1,
      metrics: [],
      rates: [
        { rate: "sync.success_rate", type: "RATIO", numerator: 19, denominator: 20, value: 0.95 },
        { rate: "attendance.mean_completion_seconds", type: "MEAN_SECONDS", numerator: 600, denominator: 4, value: 150 },
        { rate: "mystery.rate", type: "RATIO", numerator: 1, denominator: 2, value: 0.5 },
      ],
    },
    {
      weekStart: "2026-11-30",
      weekEnd: "2026-12-06",
      schoolsReporting: 1,
      metrics: [],
      // Nothing to measure this week: the verdict stays with the newest week that has a value.
      rates: [{ rate: "sync.success_rate", type: "RATIO", numerator: 0, denominator: 0 }],
    },
  ],
};

describe("buildGateCards", () => {
  const cards = buildGateCards(shapeReport(report));
  const byRate = (name: string) => cards.find((c) => c.rate === name)!;

  it("judges the newest week that has a value and keeps one point per week", () => {
    const sync = byRate("sync.success_rate");
    expect(sync.points).toHaveLength(3);
    expect(sync.points.map((p) => p?.value)).toEqual([0.8, 0.95, undefined]);
    expect(sync.latest?.code).toBe("2026-W48");
    expect(sync.status).toBe("meets");
  });

  it("marks a missing week null and a rate never measured as nothing to measure", () => {
    const att = byRate("attendance.mean_completion_seconds");
    expect(att.points.map((p) => p === null)).toEqual([true, false, true]);
    expect(att.status).toBe("below");
    const imports = byRate("import.success_rate");
    expect(imports.latest).toBeNull();
    expect(imports.status).toBe("none");
  });

  it("leaves an unknown rate untargeted", () => {
    const mystery = byRate("mystery.rate");
    expect(mystery.target).toBeUndefined();
    expect(mystery.status).toBe("untargeted");
  });

  it("tallies the verdicts", () => {
    expect(tallyGates(cards)).toEqual({ meets: 1, below: 1, judged: 2, open: 2 });
    expect(tallyGates([])).toEqual({ meets: 0, below: 0, judged: 0, open: 0 });
  });
});
