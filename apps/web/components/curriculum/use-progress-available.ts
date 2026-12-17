"use client";

import { useQueries } from "@tanstack/react-query";
import { ck, CURRICULUM_GC_MS, fetchCapabilities, fetchProgressAvailability } from "@/lib/curriculum/queries";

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

/**
 * Whether a guardian's child page offers the child's progress: one of the child's schools answered that it shows curriculum
 * progress (`progressAvailable`, the one fact the API lets a guardian read; a link without academics, a restricted or an ended
 * one answers 404). Nothing is offered until the API answered. It reads no level, so it is not audited.
 */
export function useChildProgressAvailable(schoolIds: readonly string[], studentId: string): boolean {
  const results = useQueries({
    queries: [...new Set(schoolIds)].map((schoolId) => ({
      queryKey: ck.availability(schoolId, studentId),
      queryFn: () => fetchProgressAvailability(schoolId, studentId),
      staleTime: 5 * 60_000,
      gcTime: CURRICULUM_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess && r.data.progressAvailable);
}
