import { ApiRequestError } from "@/lib/api-error";

/**
 * What a refusal of the number and card calls means for the screen. The words always come from the API (`problem.detail`,
 * already in the reader's language); the kind only decides what else the screen does.
 */
export type IdCardProblemKind = "featureOff" | "cardExists" | "generationChanged" | "notActive" | "notFound" | "denied" | "rateLimited" | "other";

const KINDS: Record<string, IdCardProblemKind> = {
  "idcard.feature_disabled": "featureOff",
  "idcard.card_exists": "cardExists",
  "student_number.generation_changed": "generationChanged",
  "idcard.person_not_active": "notActive",
  "idcard.card_not_active": "notActive",
  "idcard.card_not_found": "notFound",
  "idcard.template_not_found": "notFound",
  "idcard.staff_not_found": "notFound",
  "student.not_found": "notFound",
};

export function idCardProblemKind(error: unknown): IdCardProblemKind {
  if (!(error instanceof ApiRequestError)) return "other";
  const mapped = error.problem?.code ? KINDS[error.problem.code] : undefined;
  if (mapped) return mapped;
  if (error.status === 429) return "rateLimited";
  if (error.status === 403) return "denied";
  if (error.status === 404) return "notFound";
  return "other";
}

/** True when the school has not switched ID cards and student numbers on (403 `idcard.feature_disabled`). */
export const isFeatureOff = (error: unknown): boolean => idCardProblemKind(error) === "featureOff";
