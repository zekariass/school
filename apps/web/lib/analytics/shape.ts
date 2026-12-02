/**
 * Shapes the API's release-gate report into tables (M14a, D44). Nothing is derived here: a rate is shown as the API
 * computed it (value, numerator, denominator), a figure as stored (count, sum); this only orders and lines them up by
 * week. Metric and rate names are the API's catalogue (`analytics.domain.AnalyticsMetrics` / `AnalyticsRates`); a name this
 * list does not know is still shown, after the known ones.
 */
import type { components } from "@school/api-client";
import { weekOfDate } from "./weeks";

type S = components["schemas"];
export type ReleaseGateReport = S["ReleaseGateReport"];
export type ReleaseGateWeek = S["ReleaseGateWeek"];
export type ReleaseGateFigure = S["ReleaseGateFigure"];
export type ReleaseGateRate = S["ReleaseGateRate"];

export type Area = "adoption" | "family" | "classroom" | "learning" | "safety" | "other";

/** The metric catalogue in the API's documentation order, with the area each belongs to (spec section 133). */
export const METRICS = [
  { name: "teachers.active", area: "adoption" },
  { name: "teachers.enrolled", area: "adoption" },
  { name: "students.enrolled", area: "adoption" },
  { name: "classes.created", area: "adoption" },
  { name: "import.completed", area: "adoption" },
  { name: "import.failed", area: "adoption" },
  { name: "guardian.link.requested", area: "family" },
  { name: "guardian.link.completed", area: "family" },
  { name: "announcement.published", area: "family" },
  { name: "announcement.recipients", area: "family" },
  { name: "announcement.delivered", area: "family" },
  { name: "announcement.read", area: "family" },
  { name: "attendance.rolls.completed", area: "classroom" },
  { name: "attendance.completion_seconds", area: "classroom" },
  { name: "sync.operations.applied", area: "classroom" },
  { name: "sync.operations.duplicate", area: "classroom" },
  { name: "sync.operations.rejected", area: "classroom" },
  { name: "sync.operations.conflict", area: "classroom" },
  { name: "portfolio.items.submitted", area: "learning" },
  { name: "portfolio.items.approved", area: "learning" },
  { name: "portfolio.participating_students", area: "learning" },
  { name: "report.received", area: "safety" },
  { name: "report.first_response_seconds", area: "safety" },
  { name: "report.backlog", area: "safety" },
] as const satisfies ReadonlyArray<{ name: string; area: Exclude<Area, "other"> }>;

export type MetricName = (typeof METRICS)[number]["name"];

/** The rate catalogue in the API's order. */
export const RATES = [
  "teachers.weekly_active_rate",
  "import.success_rate",
  "guardian.link.completion_rate",
  "announcement.delivery_rate",
  "announcement.guardian_read_rate",
  "attendance.mean_completion_seconds",
  "sync.success_rate",
  "report.mean_first_response_seconds",
  "portfolio.participation_rate",
] as const;

export type RateName = (typeof RATES)[number];

/** The dimension codes the app has a word for (a role, how a link was made); any other code is shown as the API sent it. */
export const KNOWN_DIMENSIONS = ["GUARDIAN", "STUDENT", "STAFF", "TEACHER", "INVITE_LINK", "PARENT_CODE", "ADMIN", "OTHER"] as const;
export type KnownDimension = (typeof KNOWN_DIMENSIONS)[number];

export function isKnownDimension(code: string): code is KnownDimension {
  return (KNOWN_DIMENSIONS as readonly string[]).includes(code);
}

export const AREAS: readonly Area[] = ["adoption", "family", "classroom", "learning", "safety", "other"];

/** Message keys cannot contain dots: "import.completed" is the key "import_completed". */
type Underscored<S extends string> = S extends `${infer A}.${infer B}` ? `${A}_${Underscored<B>}` : S;

export function nameKey<N extends string>(name: N): Underscored<N> {
  return name.replaceAll(".", "_") as Underscored<N>;
}

const METRIC_ORDER = new Map<string, number>(METRICS.map((m, i) => [m.name, i]));
const AREA_OF = new Map<string, Area>(METRICS.map((m) => [m.name, m.area]));
const RATE_ORDER = new Map<string, number>(RATES.map((r, i) => [r, i]));

export function isKnownMetric(name: string): name is MetricName {
  return METRIC_ORDER.has(name);
}

export function isKnownRate(name: string): name is RateName {
  return RATE_ORDER.has(name);
}

export interface WeekColumn {
  /** The Monday, the column's identity. */
  weekStart: string;
  weekEnd: string;
  /** ISO week code of the Monday ("2026-W49"). */
  code: string;
  schoolsReporting: number;
}

export interface RateRow {
  rate: string;
  type: ReleaseGateRate["type"];
  /** One cell per week column; null when the API sent no such rate for that week. */
  cells: Array<{ value?: number; numerator: number; denominator: number } | null>;
}

export interface FigureRow {
  metric: string;
  /** "" when the metric has no dimension. */
  dimension: string;
  /** True for the metrics whose cell also carries a sum (seconds). */
  hasSum: boolean;
  cells: Array<{ count: number; sum?: number } | null>;
}

export interface AreaTable {
  area: Area;
  rows: FigureRow[];
}

export interface ShapedReport {
  weeks: WeekColumn[];
  rates: RateRow[];
  areas: AreaTable[];
  /** True when no week carries any figure or rate at all. */
  empty: boolean;
}

function compareNames(order: ReadonlyMap<string, number>, a: string, b: string): number {
  const ia = order.get(a);
  const ib = order.get(b);
  if (ia !== undefined && ib !== undefined) return ia - ib;
  if (ia !== undefined) return -1;
  if (ib !== undefined) return 1;
  return a.localeCompare(b);
}

/** Weeks oldest first (the API's order is kept when it is already so; a different order is sorted by the Monday). */
export function shapeReport(report: ReleaseGateReport): ShapedReport {
  const weeks = [...report.weeks].sort((a, b) => a.weekStart.localeCompare(b.weekStart));
  const columns: WeekColumn[] = weeks.map((w) => ({
    weekStart: w.weekStart,
    weekEnd: w.weekEnd,
    code: weekOfDate(w.weekStart),
    schoolsReporting: w.schoolsReporting,
  }));

  const rateNames = new Set<string>();
  const figureKeys = new Map<string, { metric: string; dimension: string }>();
  for (const w of weeks) {
    for (const r of w.rates) rateNames.add(r.rate);
    for (const f of w.metrics) {
      const dimension = f.dimension ?? "";
      figureKeys.set(`${f.metric}\u0000${dimension}`, { metric: f.metric, dimension });
    }
  }

  const rates: RateRow[] = [...rateNames]
    .sort((a, b) => compareNames(RATE_ORDER, a, b))
    .map((name) => {
      let type: RateRow["type"] = "RATIO";
      const cells = weeks.map((w) => {
        const found = w.rates.find((r) => r.rate === name);
        if (!found) return null;
        type = found.type;
        return { value: found.value, numerator: found.numerator, denominator: found.denominator };
      });
      return { rate: name, type, cells };
    });

  const byArea = new Map<Area, FigureRow[]>();
  const keys = [...figureKeys.values()].sort(
    (a, b) => compareNames(METRIC_ORDER, a.metric, b.metric) || a.dimension.localeCompare(b.dimension),
  );
  for (const { metric, dimension } of keys) {
    let hasSum = false;
    const cells = weeks.map((w) => {
      const found = w.metrics.find((f) => f.metric === metric && (f.dimension ?? "") === dimension);
      if (!found) return null;
      if (found.sum !== undefined && found.sum !== null) hasSum = true;
      return { count: found.count, sum: found.sum ?? undefined };
    });
    const area = AREA_OF.get(metric) ?? "other";
    byArea.set(area, [...(byArea.get(area) ?? []), { metric, dimension, hasSum, cells }]);
  }
  const areas = AREAS.filter((a) => byArea.has(a)).map((area) => ({ area, rows: byArea.get(area) ?? [] }));

  return { weeks: columns, rates, areas, empty: rates.length === 0 && areas.length === 0 };
}
