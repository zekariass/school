"use client";

import { useQueries } from "@tanstack/react-query";
import { fetchCapabilities, TIMETABLE_GC_MS, tk } from "@/lib/timetable/queries";

/**
 * The schools (of the ones asked about) where the timetable is switched on for the person: one small read of each school's
 * capabilities (`enabled`; a school that has the feature off answers `enabled: false`, a stranger gets 404). While the
 * answers are not in, nothing is named, so the navigation offers nothing it is not sure of.
 */
export function useTimetableSchools(schoolIds: readonly string[]): string[] {
  const ids = [...new Set(schoolIds)];
  const results = useQueries({
    queries: ids.map((schoolId) => ({
      queryKey: tk.capabilities(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 5 * 60_000,
      gcTime: TIMETABLE_GC_MS,
      retry: false,
    })),
  });
  return ids.filter((_, i) => results[i]?.isSuccess && results[i].data.enabled);
}

/** Whether the navigation offers "Timetable": the timetable is on at one of these schools. */
export function useTimetableAvailable(schoolIds: readonly string[]): boolean {
  return useTimetableSchools(schoolIds).length > 0;
}
