/**
 * The key numbers at the top of "Your numbers": the newest week that has any figure, as the API stored it. Only figures a
 * school reads at a glance and that have no dimension are listed, so nothing here is summed or derived; the target count is a
 * tally of verdicts (see `gates.ts`).
 */
import { buildGateCards, tallyGates, type GateTally } from "./gates";
import { shapeReport, type ReleaseGateReport } from "./shape";

/** The dimension-less counts a school sees first, in this order. */
export const SUMMARY_COUNTS = [
  "teachers.active",
  "classes.created",
  "attendance.rolls.completed",
  "portfolio.items.submitted",
  "report.backlog",
] as const;

export type SummaryCount = (typeof SUMMARY_COUNTS)[number];

export interface NumbersSummary {
  weekStart: string;
  weekEnd: string;
  /** ISO week code of the Monday. */
  code: string;
  /** The stored counts of that week; a metric with no row that week is absent (never 0). */
  counts: Array<{ metric: SummaryCount; count: number }>;
  /** How many rates meet their proposed target in the newest week that has a value for each (see `tallyGates`). */
  gates: GateTally;
}

/** Null when the report holds no figure or rate at all (the page then shows its empty notice). */
export function summarizeNumbers(report: ReleaseGateReport): NumbersSummary | null {
  const shaped = shapeReport(report);
  if (shaped.empty) return null;

  // The newest week with any figure or rate.
  const weeks = [...report.weeks].sort((a, b) => a.weekStart.localeCompare(b.weekStart));
  const newest = [...weeks].reverse().find((w) => w.metrics.length > 0 || w.rates.length > 0);
  if (!newest) return null;
  const column = shaped.weeks.find((w) => w.weekStart === newest.weekStart);
  if (!column) return null;

  const counts: NumbersSummary["counts"] = [];
  for (const metric of SUMMARY_COUNTS) {
    const found = newest.metrics.find((f) => f.metric === metric && !f.dimension);
    if (found) counts.push({ metric, count: found.count });
  }
  return { weekStart: column.weekStart, weekEnd: column.weekEnd, code: column.code, counts, gates: tallyGates(buildGateCards(shaped)) };
}
