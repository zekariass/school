/**
 * What the lesson-plan screens offer, from the API's capabilities only (`GET .../lesson-plans/capabilities`); nothing is
 * derived from a role, and the API checks every call again.
 */
import type { Capabilities, Status } from "./types";

export type PlansTab = "mine" | "review" | "all";

export const TAB_SCOPE = { mine: "MINE", review: "TO_REVIEW", all: "ALL" } as const satisfies Record<PlansTab, "MINE" | "TO_REVIEW" | "ALL">;

/** Whether the workspace menu offers lesson plans: the school has them on and the caller can do something with them. */
export function offersLessonPlans(caps: Capabilities | undefined): boolean {
  return !!caps?.enabled && (caps.canCreate || caps.canReview || caps.canReadAll || caps.canManage);
}

/**
 * The tabs of the list page. "Mine" for people who write (and for anybody with no other tab: their older plans); the review
 * queue for people who may decide; "All" for people who read more than their own.
 */
export function plansTabs(caps: Capabilities | undefined): PlansTab[] {
  if (!caps?.enabled) return [];
  const others: PlansTab[] = [];
  if (caps.canReview) others.push("review");
  if (caps.canReview || caps.canReadAll) others.push("all");
  return caps.canCreate || others.length === 0 ? ["mine", ...others] : others;
}

/**
 * Whether changing the plan now starts a new draft revision (the API: any change after a submission does), so the person is
 * warned before they start.
 */
export function startsNewRevision(status: Status): boolean {
  return status === "SUBMITTED" || status === "APPROVED" || status === "CHANGES_REQUESTED";
}
