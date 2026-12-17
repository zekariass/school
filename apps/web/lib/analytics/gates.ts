/**
 * The release-gate targets (spec section 133) and the pass/fail test against them.
 *
 * Section 133 names the measures but sets no numbers, so every threshold below is a PROPOSAL for the owner to confirm (the
 * screens say so wherever a target is shown). To change a gate edit `GATE_TARGETS`; nothing else holds a number. Comparing the
 * API's own rate value with a target is not deriving a figure: the value, numerator and denominator are shown as sent.
 */
import type { RateName, RateRow, ShapedReport } from "./shape";

export type GateDirection = "atLeast" | "atMost";

export interface GateTarget {
  rate: RateName;
  direction: GateDirection;
  /** A ratio (0 to 1) for a RATIO rate, seconds for a MEAN_SECONDS rate. */
  threshold: number;
}

const HOUR = 3600;

/** Proposed pilot targets, one per rate the API computes. */
export const GATE_TARGETS: readonly GateTarget[] = [
  { rate: "teachers.weekly_active_rate", direction: "atLeast", threshold: 0.7 },
  { rate: "import.success_rate", direction: "atLeast", threshold: 0.9 },
  { rate: "guardian.link.completion_rate", direction: "atLeast", threshold: 0.6 },
  { rate: "announcement.delivery_rate", direction: "atLeast", threshold: 0.95 },
  { rate: "announcement.guardian_read_rate", direction: "atLeast", threshold: 0.6 },
  // The roll time is a proxy (a roll sent in one request counts 0 s), so this gate is only an upper bound.
  { rate: "attendance.mean_completion_seconds", direction: "atMost", threshold: 120 },
  { rate: "sync.success_rate", direction: "atLeast", threshold: 0.95 },
  { rate: "report.mean_first_response_seconds", direction: "atMost", threshold: 24 * HOUR },
  { rate: "portfolio.participation_rate", direction: "atLeast", threshold: 0.3 },
];

const TARGET_OF = new Map<string, GateTarget>(GATE_TARGETS.map((t) => [t.rate, t]));

export function targetFor(rate: string): GateTarget | undefined {
  return TARGET_OF.get(rate);
}

/** `meets`/`below`: the value against the target; `none`: nothing to measure; `untargeted`: a rate this app has no target for. */
export type GateStatus = "meets" | "below" | "none" | "untargeted";

/** The test itself: inclusive at the threshold, and no value (a zero denominator) is never a pass or a fail. */
export function gateStatus(target: GateTarget | undefined, value: number | null | undefined): GateStatus {
  if (value === null || value === undefined || !Number.isFinite(value)) return "none";
  if (!target) return "untargeted";
  return (target.direction === "atLeast" ? value >= target.threshold : value <= target.threshold) ? "meets" : "below";
}

export interface GatePoint {
  weekStart: string;
  /** ISO week code of the Monday. */
  code: string;
  /** Absent when the API sent no value for that week (nothing to measure). */
  value?: number;
  numerator: number;
  denominator: number;
}

export interface GateCard {
  rate: string;
  type: RateRow["type"];
  target?: GateTarget;
  /** One entry per week of the range, oldest first; null when the API sent no such rate that week. */
  points: Array<GatePoint | null>;
  /** The newest week that has a value; null when none has. */
  latest: GatePoint | null;
  status: GateStatus;
}

/** One card per rate: the series over the weeks and the verdict of the newest week that has a value. */
export function buildGateCards(shaped: ShapedReport): GateCard[] {
  return shaped.rates.map((row) => {
    const points = row.cells.map((cell, i): GatePoint | null => {
      if (cell === null) return null;
      const week = shaped.weeks[i]!;
      return { weekStart: week.weekStart, code: week.code, value: cell.value, numerator: cell.numerator, denominator: cell.denominator };
    });
    const latest = [...points].reverse().find((p): p is GatePoint => p !== null && p.value !== undefined) ?? null;
    const target = targetFor(row.rate);
    return { rate: row.rate, type: row.type, target, points, latest, status: gateStatus(target, latest?.value) };
  });
}

export interface GateTally {
  meets: number;
  below: number;
  /** Rates with a target and a value: the denominator of "x of y meet their target". */
  judged: number;
  /** Rates with nothing to measure (no value in any week) or no target. */
  open: number;
}

export function tallyGates(cards: readonly GateCard[]): GateTally {
  const meets = cards.filter((c) => c.status === "meets").length;
  const below = cards.filter((c) => c.status === "below").length;
  return { meets, below, judged: meets + below, open: cards.length - meets - below };
}
