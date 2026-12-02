import { ApiRequestError } from "@/lib/api-error";
import type { Assessment, AssessmentStatus, AssessmentType, GradebookAssessment, GradingResult, OverrideReason, UnpublishReason } from "./types";

/** Pure helpers for what the grading screens show. Nothing here decides who may do what: that is the API's. */

/** The kinds a teacher creates here (QUIZ and ASSIGNMENT come from their own modules). */
export const CREATABLE_TYPES: readonly AssessmentType[] = ["EXAM", "PROJECT", "PARTICIPATION", "CUSTOM"];
export const STATUSES: readonly AssessmentStatus[] = ["DRAFT", "OPEN", "GRADING", "PUBLISHED"];
export const OVERRIDE_REASONS: readonly OverrideReason[] = ["CORRECTION", "MODERATION", "EXTRA_WORK", "POLICY", "OTHER"];
export const UNPUBLISH_REASONS: readonly UnpublishReason[] = ["ENTERED_IN_ERROR", "CORRECTION", "OTHER"];
export const MAX_TITLE = 200;
export const MAX_FEEDBACK = 4000;
export const MAX_COMMENT = 2000;

/** True when the API answered that the school has not turned grading on (403 `grading.feature_disabled`). */
export function isFeatureOff(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 403 && error.problem?.code === "grading.feature_disabled";
}

/** True for a 404 (the page says "nothing here" without saying why). */
export function isNothingHere(error: unknown): boolean {
  return error instanceof ApiRequestError && error.status === 404;
}

/** True when the class tab should be offered: the list was answered, or failed for a reason other than the switch being off. */
export function tabAvailable(state: { isSuccess: boolean; isError: boolean; error: unknown }): boolean {
  return state.isSuccess || (state.isError && !isFeatureOff(state.error));
}

/** A student's mark as the cell of a report shows it: "34 / 40", or absent and excused as words (the caller names them). */
export function markText(result: { score?: number | null; maxScore?: number | null; absent?: boolean; excused?: boolean }): { kind: "absent" | "excused" | "score" | "none"; score?: number; max?: number } {
  if (result.absent) return { kind: "absent" };
  if (result.excused) return { kind: "excused" };
  if (result.score === undefined || result.score === null) return { kind: "none" };
  return { kind: "score", score: result.score, ...(result.maxScore !== undefined && result.maxScore !== null ? { max: result.maxScore } : {}) };
}

/** The key (under `school.grading.status.`) naming where an assessment stands. */
export const statusKey = (status: AssessmentStatus): AssessmentStatus => status;

/** An assessment that is not yet published and may therefore be edited, according to the API's `canWrite` of the grid. */
export const isPublished = (a: Pick<Assessment, "status">): boolean => a.status === "PUBLISHED";

/** The marked count line of an assessment: "12 of 28 marked". Counts come from the API. */
export function progressOf(a: Pick<Assessment, "counts">): { marked: number; of: number; done: boolean } {
  const counted = a.counts.marked + a.counts.absent + a.counts.excused;
  return { marked: counted, of: a.counts.students, done: a.counts.students > 0 && counted >= a.counts.students };
}

/** Results by cell for a gradebook answer. */
export function resultsByCell(results: readonly GradingResult[]): Record<string, GradingResult> {
  const out: Record<string, GradingResult> = {};
  for (const r of results) out[`${r.assessmentId}:${r.studentId}`] = r;
  return out;
}

/** Period lines by student, for the one subject and period the gradebook was asked about. */
export function indexBy<T, K extends string>(items: readonly T[], key: (item: T) => K): Record<K, T> {
  const out = {} as Record<K, T>;
  for (const item of items) out[key(item)] = item;
  return out;
}

/** Columns the grid shows, in the API's order, and which of them the caller may edit. */
export function writableColumns(assessments: readonly Pick<GradebookAssessment, "canWrite" | "status">[]): boolean[] {
  return assessments.map((a) => a.canWrite && a.status !== "PUBLISHED");
}

/** A text kept per language: the viewer's language, else English, else the first the API sent. */
export function localizedText(map: Readonly<Record<string, string>> | undefined, locale: string): string {
  if (!map) return "";
  return map[locale] ?? map.en ?? Object.values(map)[0] ?? "";
}
