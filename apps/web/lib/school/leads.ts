import type { components } from "@school/api-client";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";

type S = components["schemas"];

export type SafeguardingLead = S["SafeguardingLeadView"];
export type LeadCapability = S["SafeguardingCapabilityView"];

/** Lead names are need-to-know: kept in memory only, for a short while (the same three minutes as the other sensitive lists). */
export const LEADS_GC_MS = 3 * 60_000;

export const leadKeys = {
  list: (schoolId: string) => ["school", schoolId, "safeguarding-leads", "list"] as const,
  capability: (schoolId: string) => ["school", schoolId, "safeguarding-leads", "capability"] as const,
};

export const fetchLeads = async (schoolId: string) =>
  unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/safeguarding/leads", { params: { path: { schoolId } } }));

/** Needs `school.settings.manage`; the screen shows the notice only when it is answered. */
export const fetchLeadCapability = async (schoolId: string) =>
  unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/safeguarding/capability", { params: { path: { schoolId } } }));

export type LeadNotice = "featuresWithoutLead" | "noLead" | "lastLead" | "ok";

/**
 * What to tell the people who manage the leads, from the API's own facts (nothing is decided here: the API refuses the
 * removal of the last lead while student features are on, and the screen shows its sentence when that happens).
 */
export function leadNotice(capability: LeadCapability): LeadNotice {
  if (capability.studentFeaturesOnWithoutLead) return "featuresWithoutLead";
  if (!capability.hasLead) return "noLead";
  if (capability.leadCount === 1 && capability.leadRequiredForStudentFeatures && (capability.studentMessagingEnabled || capability.studentContributionsEnabled)) {
    return "lastLead";
  }
  return "ok";
}
