import type { components } from "@school/api-client";
import { ApiRequestError } from "@/lib/api-error";

type S = components["schemas"];

export type RolloverPreview = S["RolloverPreview"];
export type RolloverPlan = S["RolloverPlan"];
export type PlannedClass = S["PlannedClass"];
export type PlannedMove = S["PlannedMove"];
export type RolloverJob = S["RolloverJobView"];
export type PreviewBody = S["PreviewRequest"];
export type ClassOverride = S["ClassOverride"];

/**
 * Pure rules of the year-end rollover wizard (U-13). The API decides everything: who is promoted, held back or graduates, which
 * classes are created or reused, what is skipped and why. This file only turns the administrator's choices into a request and
 * the API's plan into what the screen shows. Student ids only: names come from the class rosters the screen already reads.
 */

/** What the administrator chose; `overrides` is keyed by the old class's id. */
export interface RolloverChoices {
  fromYearId: string;
  toYearId: string;
  copyLeadTeacher: boolean;
  heldBack: readonly string[];
  overrides: Readonly<Record<string, ClassChoice>>;
}

export interface ClassChoice {
  skip?: boolean;
  /** The next year's class name; blank means the API's default (the grade code moved up). */
  name?: string;
  /** Promote to this grade level instead of the next one; blank means the next one. */
  targetGradeLevelId?: string;
}

export const emptyChoices = (fromYearId = "", toYearId = ""): RolloverChoices => ({
  fromYearId,
  toYearId,
  copyLeadTeacher: false,
  heldBack: [],
  overrides: {},
});

/** Whether the two years are chosen and differ (the API answers `rollover.same_year` otherwise). */
export function yearsReady(choices: Pick<RolloverChoices, "fromYearId" | "toYearId">): boolean {
  return !!choices.fromYearId && !!choices.toYearId && choices.fromYearId !== choices.toYearId;
}

/**
 * The preview request, in a stable order (sorted ids, only overrides that change something, trimmed names), so the same choices
 * always give the same body: the fingerprint below and the `Idempotency-Key` of a retried preview depend on it.
 */
export function previewBody(choices: RolloverChoices): PreviewBody {
  const classOverrides: ClassOverride[] = Object.keys(choices.overrides)
    .sort()
    .flatMap((sourceClassId) => {
      const choice = choices.overrides[sourceClassId]!;
      const name = choice.name?.trim();
      const override: ClassOverride = { sourceClassId };
      if (choice.skip) override.skip = true;
      if (!choice.skip && name) override.name = name;
      if (!choice.skip && choice.targetGradeLevelId) override.targetGradeLevelId = choice.targetGradeLevelId;
      return Object.keys(override).length > 1 ? [override] : [];
    });
  const body: PreviewBody = {
    fromYearId: choices.fromYearId,
    toYearId: choices.toYearId,
    copyLeadTeacher: choices.copyLeadTeacher,
  };
  const heldBack = [...new Set(choices.heldBack)].sort();
  if (heldBack.length > 0) body.heldBackStudentIds = heldBack;
  if (classOverrides.length > 0) body.classOverrides = classOverrides;
  return body;
}

/** The request as text: two equal fingerprints mean the same preview. */
export const choicesFingerprint = (choices: RolloverChoices): string => JSON.stringify(previewBody(choices));

/** The shown plan no longer matches the choices: the administrator must preview again before committing. */
export function previewIsStale(previewedFingerprint: string | null, choices: RolloverChoices): boolean {
  return previewedFingerprint !== choicesFingerprint(choices);
}

export function toggleHeldBack(choices: RolloverChoices, studentId: string): RolloverChoices {
  const heldBack = choices.heldBack.includes(studentId)
    ? choices.heldBack.filter((id) => id !== studentId)
    : [...choices.heldBack, studentId];
  return { ...choices, heldBack };
}

export function setClassChoice(choices: RolloverChoices, sourceClassId: string, patch: ClassChoice): RolloverChoices {
  const next = { ...choices.overrides[sourceClassId], ...patch };
  const overrides = { ...choices.overrides, [sourceClassId]: next };
  return { ...choices, overrides };
}

/** Where one student goes, as the plan says. */
export type StudentPlace =
  | { kind: "PROMOTE" | "REPEAT"; targetClassName?: string | undefined; targetGradeLevelName?: string | undefined; reused: boolean }
  | { kind: "GRADUATE" }
  | { kind: "SKIPPED"; reason: string };

/** Every student of one old class and where the plan puts them. */
export function placesInClass(planned: PlannedClass): Map<string, StudentPlace> {
  const places = new Map<string, StudentPlace>();
  for (const move of planned.moves) {
    for (const studentId of move.studentIds) {
      places.set(
        studentId,
        move.kind === "GRADUATE"
          ? { kind: "GRADUATE" }
          : {
              kind: move.kind,
              targetClassName: move.targetClassName,
              targetGradeLevelName: move.targetGradeLevelName,
              reused: !!move.existingClassId,
            },
      );
    }
  }
  for (const skipped of planned.skippedStudents) places.set(skipped.studentId, { kind: "SKIPPED", reason: skipped.reason });
  return places;
}

/** The plan's classes with the ones that need a look first: skipped and empty ones after the planned ones, each group by name. */
export function orderedClasses(plan: RolloverPlan): PlannedClass[] {
  const rank = (c: PlannedClass) => (c.status === "PLANNED" ? 0 : c.status === "EMPTY" ? 1 : 2);
  return [...plan.classes].sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name, undefined, { numeric: true }));
}

const CONFLICTS = ["CLASS_NO_GRADE_LEVEL", "MULTIPLE_CLASSES", "HELD_BACK_NOT_FOUND", "OVERRIDE_UNKNOWN_CLASS"] as const;
const CLASS_SKIPS = ["CLASS_ARCHIVED", "SKIPPED_BY_REQUEST", "NO_GRADE_LEVEL"] as const;
const STUDENT_SKIPS = ["NOT_ENROLLED", "MULTIPLE_CLASSES"] as const;

export type ConflictCode = (typeof CONFLICTS)[number] | "OTHER";
export type ClassSkipReason = (typeof CLASS_SKIPS)[number] | "OTHER";
export type StudentSkipReason = (typeof STUDENT_SKIPS)[number] | "OTHER";

/** A code the screen has a sentence for, else OTHER (a newer API may add codes: they still show, with a generic sentence). */
export const conflictCode = (code: string): ConflictCode => ((CONFLICTS as readonly string[]).includes(code) ? (code as ConflictCode) : "OTHER");
export const classSkipReason = (reason: string | undefined): ClassSkipReason =>
  reason && (CLASS_SKIPS as readonly string[]).includes(reason) ? (reason as ClassSkipReason) : "OTHER";
export const studentSkipReason = (reason: string): StudentSkipReason =>
  (STUDENT_SKIPS as readonly string[]).includes(reason) ? (reason as StudentSkipReason) : "OTHER";

/** A job that stopped half way (a class failed, the connection dropped): committing it again continues where it stopped. */
export const canResume = (job: Pick<RolloverJob, "status">): boolean => job.status === "COMMITTING";

/** Something to commit: the preview has at least one class that moves students. */
export function hasWork(plan: RolloverPlan): boolean {
  return plan.totals.promoted + plan.totals.heldBack + plan.totals.graduating > 0;
}

/** What a refused commit means for the screen. */
export type CommitProblem = "planChanged" | "superseded" | "notFound" | "other";

export function commitProblem(error: unknown): CommitProblem {
  if (!(error instanceof ApiRequestError)) return "other";
  const code = error.problem?.code;
  if (code === "rollover.plan_changed") return "planChanged";
  if (code === "rollover.cancelled") return "superseded";
  if (code === "rollover.not_found") return "notFound";
  return "other";
}
