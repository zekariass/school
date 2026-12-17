"use client";

import { useQuery } from "@tanstack/react-query";
import { useSchool } from "@/components/school/school-context";
import { fetchBilling, SCHOOL_BILLING_GC_MS, sbk } from "@/lib/school-billing/billing";
import { SP } from "@/lib/school/access";

/**
 * Whether the school has billing with the platform switched on, for the menu: the plan answers 200 for a plan manager of a school
 * with billing on, 403 `school_billing.disabled` otherwise. Only asked of plan managers; any failure is "not available" (the API
 * decides on every call).
 */
export function useSchoolBillingAvailable(options: { enabled?: boolean } = {}) {
  const { school, permissions } = useSchool();
  return useQuery({
    queryKey: sbk.availability(school.id),
    queryFn: async () => {
      try {
        await fetchBilling(school.id);
        return true;
      } catch {
        return false;
      }
    },
    enabled: (options.enabled ?? true) && permissions.has(SP.planManage),
    staleTime: 5 * 60_000,
    gcTime: SCHOOL_BILLING_GC_MS,
    retry: false,
  });
}
