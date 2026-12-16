import type { GenerateRequest, GenerationJob, GenerationSummary, UnplacedLessons } from "./queries";

/**
 * The pure rules of the generator screens (M38): what the form sends, how a run is read, and how the unplaced lessons are
 * grouped. The API decides everything (it checks every limit again); nothing here is policy.
 */

export type ExistingLessons = NonNullable<GenerateRequest["existing"]>;
export type UnplacedReason = UnplacedLessons["reason"];

export const EXISTING_CHOICES: readonly ExistingLessons[] = ["KEEP_LOCKED", "KEEP_ALL", "KEEP_NONE"];

/** The server's default search time; its own maximum applies (the API answers 400 above it). */
export const DEFAULT_TIME_LIMIT_SECONDS = 20;
export const MIN_TIME_LIMIT_SECONDS = 1;
export const MAX_TIME_LIMIT_SECONDS = 120;

/** How often a running generation is asked about, in ms (scaled by the data saver where it is polled). */
export const GENERATION_POLL_MS = 2_000;

export interface GenerateForm {
  existing: ExistingLessons;
  /** The text of the number input, so that a half-typed value is kept. */
  timeLimit: string;
  /** Saturday is a working day too. */
  sixDays: boolean;
}

export const DEFAULT_GENERATE_FORM: GenerateForm = { existing: "KEEP_LOCKED", timeLimit: String(DEFAULT_TIME_LIMIT_SECONDS), sixDays: false };

export function parseTimeLimit(value: string): number | null {
  if (!/^\d{1,3}$/.test(value.trim())) return null;
  return Number(value.trim());
}

export type GenerateProblem = "required" | "timeLimit";

export function validateGenerateForm(form: GenerateForm): GenerateProblem | null {
  if (form.timeLimit.trim() === "") return "required";
  const seconds = parseTimeLimit(form.timeLimit);
  return seconds === null || seconds < MIN_TIME_LIMIT_SECONDS || seconds > MAX_TIME_LIMIT_SECONDS ? "timeLimit" : null;
}

/** The request body: weekdays are Monday to Friday (Saturday too on request); the seed is left to the server so a run is repeatable. */
export function generateRequest(form: GenerateForm): GenerateRequest {
  return {
    existing: form.existing,
    timeLimitSeconds: parseTimeLimit(form.timeLimit) ?? DEFAULT_TIME_LIMIT_SECONDS,
    weekdays: form.sixDays ? [1, 2, 3, 4, 5, 6] : [1, 2, 3, 4, 5],
  };
}

export const isActive = (job: Pick<GenerationJob, "status">): boolean => job.status === "QUEUED" || job.status === "RUNNING";

/** The newest run (the API lists them newest first). */
export function latestJob(jobs: readonly GenerationJob[] | undefined): GenerationJob | null {
  return jobs && jobs.length > 0 ? jobs[0] : null;
}

/** True when a run of this list is still going: the page polls only then. */
export const hasActiveJob = (jobs: readonly GenerationJob[] | undefined): boolean => (jobs ?? []).some(isActive);

/** The catalog key suffix (`school.timetable.generator.reasons.*`) of a reason. */
export function reasonKey(reason: UnplacedReason): string {
  return reason;
}

/** The numbers each reason's sentence needs; the API sends two numbers whose meaning depends on the reason. */
export function reasonValues(item: Pick<UnplacedLessons, "a" | "b">): { a: number; b: number } {
  return { a: item.a, b: item.b };
}

/** Reasons that the school can fix in its data (a teacher, a room, a limit), first; "not found" last (a longer search may help). */
const REASON_ORDER: readonly UnplacedReason[] = [
  "TEACHER_OVERLOADED",
  "CLASS_OVERLOADED",
  "NO_ROOM",
  "MAX_PER_DAY",
  "NO_COMMON_SLOT",
  "ROOM_BUSY",
  "NOT_FOUND",
];

export function sortUnplaced(items: readonly UnplacedLessons[]): UnplacedLessons[] {
  return [...items].sort(
    (x, y) =>
      REASON_ORDER.indexOf(x.reason) - REASON_ORDER.indexOf(y.reason) ||
      (x.className ?? "").localeCompare(y.className ?? "") ||
      (x.subjectName ?? "").localeCompare(y.subjectName ?? ""),
  );
}

export interface ResultNumbers {
  placed: number;
  unplaced: number;
  kept: number;
  groups: number;
  /** Everything the requirements asked for was placed. */
  complete: boolean;
}

/** The headline numbers of a finished run, as the API sent them. */
export function resultNumbers(summary: GenerationSummary): ResultNumbers {
  return {
    placed: summary.placedLessons,
    unplaced: summary.unplacedLessons,
    kept: summary.keptLessons,
    groups: summary.unplaced.length,
    complete: summary.unplacedLessons === 0,
  };
}

/** The share of the first penalty that the improvement removed, 0 to 100 (0 when there was nothing to improve). */
export function improvementPercent(summary: GenerationSummary): number {
  if (summary.initialPenalty <= 0) return 0;
  const gained = Math.max(0, summary.initialPenalty - summary.penalty.total);
  return Math.round((100 * gained) / summary.initialPenalty);
}

// --- teacher availability ---------------------------------------------------------------------------------

export interface Slot {
  weekday: number;
  periodNo: number | null;
}

export const slotKey = (weekday: number, periodNo: number | null): string => `${weekday}:${periodNo ?? "day"}`;

/** The set of unavailable slots of a teacher as the API sent them. */
export function slotSet(slots: readonly { weekday: number; periodNo?: number | null }[]): Set<string> {
  return new Set(slots.map((s) => slotKey(s.weekday, s.periodNo ?? null)));
}

/** A whole day covers its periods; a period of a covered day reads as unavailable. */
export function isUnavailable(set: ReadonlySet<string>, weekday: number, periodNo: number): boolean {
  return set.has(slotKey(weekday, null)) || set.has(slotKey(weekday, periodNo));
}

/** Toggles one period (a whole-day mark is left alone: clear the day first). */
export function togglePeriod(set: ReadonlySet<string>, weekday: number, periodNo: number): Set<string> {
  const next = new Set(set);
  const key = slotKey(weekday, periodNo);
  if (next.has(key)) next.delete(key);
  else next.add(key);
  return next;
}

/** Toggles a whole day: marking it drops the day's single periods (they are covered), clearing it leaves the day free. */
export function toggleDay(set: ReadonlySet<string>, weekday: number): Set<string> {
  const next = new Set(set);
  const key = slotKey(weekday, null);
  if (next.has(key)) {
    next.delete(key);
    return next;
  }
  for (const k of [...next]) if (k.startsWith(`${weekday}:`)) next.delete(k);
  next.add(key);
  return next;
}

/** The request body: ordered by weekday, whole days first. */
export function availabilityRequest(set: ReadonlySet<string>): { unavailable: { weekday: number; periodNo?: number }[] } {
  const slots: { weekday: number; periodNo?: number }[] = [...set].map((k) => {
    const [weekday, period] = k.split(":");
    return period === "day" ? { weekday: Number(weekday) } : { weekday: Number(weekday), periodNo: Number(period) };
  });
  slots.sort((x, y) => x.weekday - y.weekday || (x.periodNo ?? 0) - (y.periodNo ?? 0));
  return { unavailable: slots };
}

export const sameSlots = (a: ReadonlySet<string>, b: ReadonlySet<string>): boolean => a.size === b.size && [...a].every((k) => b.has(k));
