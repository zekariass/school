import { instantToLocal, localToInstant } from "@/lib/feed/schedule";
import type { GradingItem, ResultsRelease, Sitting, SittingRequest, StudentStatus } from "./types";

/** The schedule of an exam as the form holds it. Times are wall-clock values (`datetime-local`) in the school's zone. Pure. */
export interface SittingState {
  opensAt: string;
  closesAt: string;
  duration: string;
  grace: string;
  singleDevice: boolean;
  shuffleQuestions: boolean;
  shuffleOptions: boolean;
  resultsRelease: ResultsRelease;
  perPage: string;
  /** One address or range per line. */
  networks: string;
}

export const RESULTS_RELEASES: readonly ResultsRelease[] = ["NEVER", "MANUAL", "AFTER_CLOSE"];
export const MAX_NETWORKS = 20;
export const MAX_NETWORK_LENGTH = 49;

/** The API's own defaults. */
export const emptySitting = (): SittingState => ({
  opensAt: "",
  closesAt: "",
  duration: "60",
  grace: "10",
  singleDevice: true,
  shuffleQuestions: true,
  shuffleOptions: true,
  resultsRelease: "MANUAL",
  perPage: "5",
  networks: "",
});

export function sittingState(sitting: Sitting): SittingState {
  return {
    opensAt: instantToLocal(sitting.opensAt, sitting.timeZone) ?? "",
    closesAt: instantToLocal(sitting.closesAt, sitting.timeZone) ?? "",
    duration: String(sitting.durationMinutes),
    grace: String(sitting.graceSeconds),
    singleDevice: sitting.singleDevice,
    shuffleQuestions: sitting.shuffleQuestions,
    shuffleOptions: sitting.shuffleOptions,
    resultsRelease: sitting.resultsRelease,
    perPage: String(sitting.questionsPerPage),
    networks: sitting.allowedNetworks.join("\n"),
  };
}

export const networkLines = (text: string): string[] =>
  text
    .split(/[\n,]/)
    .map((line) => line.trim())
    .filter(Boolean);

export type SittingProblem =
  | "opensRequired"
  | "closesRequired"
  | "windowOrder"
  | "windowTooLong"
  | "durationInvalid"
  | "graceInvalid"
  | "perPageInvalid"
  | "networksTooMany"
  | "networkTooLong";

const whole = (text: string, min: number, max: number): boolean => /^\d+$/.test(text.trim()) && Number(text) >= min && Number(text) <= max;

export function sittingProblems(state: SittingState, timeZone: string): SittingProblem[] {
  const out: SittingProblem[] = [];
  const opens = state.opensAt ? localToInstant(state.opensAt, timeZone) : null;
  const closes = state.closesAt ? localToInstant(state.closesAt, timeZone) : null;
  if (!opens) out.push("opensRequired");
  if (!closes) out.push("closesRequired");
  if (opens && closes && closes.getTime() <= opens.getTime()) out.push("windowOrder");
  if (opens && closes && closes.getTime() - opens.getTime() > 31 * 86_400_000) out.push("windowTooLong");
  if (!whole(state.duration, 1, 480)) out.push("durationInvalid");
  if (!whole(state.grace, 0, 60)) out.push("graceInvalid");
  if (!whole(state.perPage, 1, 50)) out.push("perPageInvalid");
  const networks = networkLines(state.networks);
  if (networks.length > MAX_NETWORKS) out.push("networksTooMany");
  if (networks.some((n) => n.length > MAX_NETWORK_LENGTH)) out.push("networkTooLong");
  return out;
}

/** The whole schedule (the API replaces it). Call only without problems. */
export function sittingRequest(state: SittingState, timeZone: string): SittingRequest {
  return {
    opensAt: localToInstant(state.opensAt, timeZone)!.toISOString(),
    closesAt: localToInstant(state.closesAt, timeZone)!.toISOString(),
    durationMinutes: Number(state.duration),
    graceSeconds: Number(state.grace),
    singleDevice: state.singleDevice,
    shuffleQuestions: state.shuffleQuestions,
    shuffleOptions: state.shuffleOptions,
    resultsRelease: state.resultsRelease,
    questionsPerPage: Number(state.perPage),
    allowedNetworks: networkLines(state.networks),
  };
}

/** Which steps the sitting offers, from what the API said. */
export function sittingActions(sitting: Pick<Sitting, "canManage" | "state" | "accessCodeSet">) {
  const open = sitting.canManage && sitting.state !== "CLOSED";
  return {
    /** Changed and cancelled only before it opens. */
    change: sitting.canManage && sitting.state === "SCHEDULED",
    newCode: open,
    removeCode: open && sitting.accessCodeSet,
    accommodations: sitting.canManage,
    addTime: open,
  };
}

export const extraTimeValid = (text: string): boolean => whole(text, 1, 100);

/** How many students are at each stage, for the numbers above the list. */
export function summarizeStatus(students: readonly Pick<StudentStatus, "state">[]) {
  const out = { notStarted: 0, running: 0, handedIn: 0 };
  for (const student of students) {
    if (student.state === "NOT_STARTED") out.notStarted += 1;
    else if (student.state === "IN_PROGRESS") out.running += 1;
    else out.handedIn += 1;
  }
  return out;
}

export interface QueueRow {
  attemptId: string;
  studentName?: string;
  /** Essays that wait for points. */
  waiting: number;
  /** Short texts the machine did not accept. */
  toCheck: number;
}

/** The grading queue by attempt, in the order the API sent it. */
export function queueRows(items: readonly GradingItem[]): QueueRow[] {
  const rows = new Map<string, QueueRow>();
  for (const item of items) {
    const row = rows.get(item.attemptId) ?? { attemptId: item.attemptId, ...(item.studentName ? { studentName: item.studentName } : {}), waiting: 0, toCheck: 0 };
    if (item.needsGrading) row.waiting += 1;
    else row.toCheck += 1;
    rows.set(item.attemptId, row);
  }
  return [...rows.values()];
}
