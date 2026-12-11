/**
 * The marketplace report as the screen shows it (M49w): the API's counts sorted into the figures the page names, classroom seconds
 * as minutes, and per currency the money lines with a flag where no exchange rate was set. Nothing is added up across currencies
 * and nothing is invented: a metric the screen does not know is listed with the API's own description.
 */
import type { ReportCount, ReportMoney, TutoringReport } from "./marketplace";

export const KNOWN_COUNTS = {
  tutorsRegistered: "marketplace.tutors.registered",
  trialsStarted: "marketplace.trials.started",
  runsPaid: "marketplace.runs.paid",
  bookingsPaid: "marketplace.bookings.paid",
  groupSectionsPublished: "marketplace.group_sections.published",
  groupEnrolmentsPaid: "marketplace.group_enrolments.paid",
  homeRequestsCreated: "marketplace.home_requests.created",
} as const;
export type HeadlineId = keyof typeof KNOWN_COUNTS;
export const RUNS_BY_STATUS = "marketplace.runs.status";
export const CLASSROOM_SECONDS = "marketplace.classroom.seconds";
/** The classroom's dimensions, `<TEACHING>_<MEDIA>`, in the order shown. */
export const CLASSROOM_DIMENSIONS = ["INDIVIDUAL_VIDEO", "INDIVIDUAL_AUDIO", "GROUP_VIDEO", "GROUP_AUDIO"] as const;
export type ClassroomDimension = (typeof CLASSROOM_DIMENSIONS)[number];

export interface ReportSummary {
  visibleListings: number;
  /** Each named count, summed over its dimensions (0 when the API sent none). */
  headline: Record<HeadlineId, number>;
  /** Tutors by the status of their latest run (the API's codes, in its order). */
  runsByStatus: { status: string; count: number }[];
  /** Classroom seats measured and their minutes (seconds / 60, rounded), per teaching type and media. */
  classroom: { dimension: string; seats: number; minutes: number }[];
  totalClassroomMinutes: number;
  /** Counts of metrics this screen has no words for: the API's description is shown. */
  other: { metric: string; dimension?: string; count: number; description?: string }[];
  money: MoneySummary[];
}

export interface MoneySummary {
  line: ReportMoney;
  currencyCode: string;
  /** True when the provider cost (and so the contribution) could not be converted: no exchange rate for the currency. */
  rateMissing: boolean;
}

const KNOWN_METRICS = new Set<string>([...Object.values(KNOWN_COUNTS), RUNS_BY_STATUS, CLASSROOM_SECONDS]);
const count = (c: ReportCount) => c.count ?? 0;

/** Seconds to whole minutes, rounded half up. */
export function secondsToMinutes(seconds: number | undefined): number {
  return seconds && seconds > 0 ? Math.round(seconds / 60) : 0;
}

export function summarizeReport(report: TutoringReport): ReportSummary {
  const counts = report.counts ?? [];
  const headline = Object.fromEntries(
    (Object.keys(KNOWN_COUNTS) as HeadlineId[]).map((id) => [id, counts.filter((c) => c.metric === KNOWN_COUNTS[id]).reduce((sum, c) => sum + count(c), 0)]),
  ) as Record<HeadlineId, number>;

  const runsByStatus: { status: string; count: number }[] = [];
  for (const c of counts.filter((c) => c.metric === RUNS_BY_STATUS)) {
    const status = c.dimension ?? "";
    const existing = runsByStatus.find((r) => r.status === status);
    if (existing) existing.count += count(c);
    else runsByStatus.push({ status, count: count(c) });
  }

  const classroomRows = new Map<string, { dimension: string; seats: number; seconds: number }>();
  for (const c of counts.filter((c) => c.metric === CLASSROOM_SECONDS)) {
    const dimension = c.dimension ?? "";
    const row = classroomRows.get(dimension) ?? { dimension, seats: 0, seconds: 0 };
    row.seats += count(c);
    row.seconds += c.sum ?? 0;
    classroomRows.set(dimension, row);
  }
  const rank = (d: string) => {
    const i = (CLASSROOM_DIMENSIONS as readonly string[]).indexOf(d);
    return i < 0 ? CLASSROOM_DIMENSIONS.length : i;
  };
  const classroom = [...classroomRows.values()]
    .sort((a, b) => rank(a.dimension) - rank(b.dimension))
    .map((row) => ({ dimension: row.dimension, seats: row.seats, minutes: secondsToMinutes(row.seconds) }));
  const totalClassroomMinutes = secondsToMinutes([...classroomRows.values()].reduce((sum, row) => sum + row.seconds, 0));

  const other = counts
    .filter((c) => !KNOWN_METRICS.has(c.metric ?? ""))
    .map((c) => ({ metric: c.metric ?? "", dimension: c.dimension, count: count(c), description: c.description }));

  const money = (report.money ?? [])
    .filter((line) => !!line.currencyCode)
    .map((line) => ({
      line,
      currencyCode: line.currencyCode ?? "",
      rateMissing: line.providerCostEstimatedMinor === undefined || line.providerCostEstimatedMinor === null || line.contributionMinor === undefined || line.contributionMinor === null,
    }));

  return { visibleListings: report.visibleListings ?? 0, headline, runsByStatus, classroom, totalClassroomMinutes, other, money };
}

/** A basis-point rate as a percentage ("15 %" from 1500): two decimals at most, trailing zeros dropped. */
export function bpsToPercent(bps: number | undefined): number {
  return bps === undefined ? 0 : Math.round(bps) / 100;
}

/** An amount in millionths of a currency as major units (2000 micro = 0.002). */
export function microToMajor(micro: number | undefined): number {
  return micro === undefined ? 0 : micro / 1_000_000;
}

/** An amount in millionths of `currency` as the person reads it ("$0.002"), with up to six decimals and at least the currency's own. */
export function formatMicro(micro: number | undefined, currency: string | undefined, locale: string): string {
  const major = microToMajor(micro);
  if (!currency) return new Intl.NumberFormat(locale, { maximumFractionDigits: 6 }).format(major);
  try {
    const digits = new Intl.NumberFormat("en", { style: "currency", currency }).resolvedOptions().maximumFractionDigits ?? 2;
    return new Intl.NumberFormat(locale, { style: "currency", currency, minimumFractionDigits: Math.min(digits, 6), maximumFractionDigits: 6 }).format(major);
  } catch {
    return `${major} ${currency}`;
  }
}
