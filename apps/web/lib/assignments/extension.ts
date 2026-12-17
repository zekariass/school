import { instantToLocal, localToInstant } from "@/lib/feed/schedule";
import type { Extension, ExtensionBody, ExtensionReason } from "./types";

/**
 * One student's or one group's own deadline. Times are picked on the school's clock; whether the date is in the future and
 * later than the assignment's is the API's call (its sentence is shown).
 */
export const EXTENSION_REASONS: readonly ExtensionReason[] = ["ILLNESS", "ABSENCE", "SUPPORT_NEEDS", "TECHNICAL_PROBLEM", "OTHER"];

export type ExtensionTarget = { studentId: string } | { groupId: string };

export interface ExtensionForm {
  dueLocal: string;
  lateUntilLocal: string;
  reason: ExtensionReason | "";
}

export function extensionForm(existing: Pick<Extension, "dueAt" | "lateUntil" | "reasonCode"> | undefined, timeZone: string): ExtensionForm {
  return {
    dueLocal: existing ? (instantToLocal(existing.dueAt, timeZone) ?? "") : "",
    lateUntilLocal: existing?.lateUntil ? (instantToLocal(existing.lateUntil, timeZone) ?? "") : "",
    reason: existing?.reasonCode ?? "",
  };
}

export type ExtensionProblem = "dueRequired" | "lateUntilInvalid" | "reasonRequired";

export function extensionProblems(form: ExtensionForm, timeZone: string, allowLate: boolean): ExtensionProblem[] {
  const out: ExtensionProblem[] = [];
  if (!localToInstant(form.dueLocal, timeZone)) out.push("dueRequired");
  if (allowLate && form.lateUntilLocal && !localToInstant(form.lateUntilLocal, timeZone)) out.push("lateUntilInvalid");
  if (!form.reason) out.push("reasonRequired");
  return out;
}

export function extensionBody(form: ExtensionForm, target: ExtensionTarget, timeZone: string, allowLate: boolean): ExtensionBody {
  const lateUntil = allowLate && form.lateUntilLocal ? localToInstant(form.lateUntilLocal, timeZone)?.toISOString() : undefined;
  return {
    ...target,
    dueAt: localToInstant(form.dueLocal, timeZone)!.toISOString(),
    ...(lateUntil ? { lateUntil } : {}),
    reasonCode: form.reason as ExtensionReason,
  };
}

/** The extension of one student or one group among those the API listed. */
export function extensionOf(extensions: readonly Extension[], target: ExtensionTarget): Extension | undefined {
  return extensions.find((x) => ("studentId" in target ? x.studentId === target.studentId : x.groupId === target.groupId));
}
