import type { SchoolStatus } from "./queries";

const ALL_STATUSES: readonly SchoolStatus[] = ["ONBOARDING", "ACTIVE", "SUSPENDED", "ARCHIVED"];

/** The API's rule: ARCHIVED is final and a school never returns to ONBOARDING. */
export function allowedStatusChanges(current: SchoolStatus): SchoolStatus[] {
  if (current === "ARCHIVED") return [];
  return ALL_STATUSES.filter((s) => s !== current && s !== "ONBOARDING");
}

/** Suspending locks the school's people out and archiving is final: both are confirmed first. */
export type ConfirmedStatus = "SUSPENDED" | "ARCHIVED";

export function needsConfirmation(next: SchoolStatus): next is ConfirmedStatus {
  return next === "SUSPENDED" || next === "ARCHIVED";
}
