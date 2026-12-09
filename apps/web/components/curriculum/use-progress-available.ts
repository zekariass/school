"use client";

import { useQueries } from "@tanstack/react-query";
import { ck, CURRICULUM_GC_MS, fetchCapabilities } from "@/lib/curriculum/queries";

/**
 * Whether the navigation offers "Progress": the curriculum is switched on (`enabled` of the school's curriculum capabilities)
 * at one of these schools. The answer is the API's; nothing is offered while it is not in, and a school without the feature
 * (or one that answers 403 or 404) offers nothing.
 */
export function useProgressAvailable(schoolIds: readonly string[]): boolean {
  const results = useQueries({
    queries: [...new Set(schoolIds)].map((schoolId) => ({
      queryKey: ck.capabilities(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 5 * 60_000,
      gcTime: CURRICULUM_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess && r.data.enabled);
}
