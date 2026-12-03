import { useInfiniteQuery, useQueries, useQuery, type QueryClient } from '@tanstack/react-query';

import { mergeResults, offersResults } from './family';
import { GRADING_GC_MS, GRADING_ROOT, capabilitiesKey, nextGradingPage, periodGradesKey, periodResultsKey, resultsKey } from './keys';
import { fetchCapabilities, fetchPeriodGrades, fetchPeriodResults, fetchResults } from './requests';
import { isFeatureOff, isNothingHere } from './state';
import type { FamilyResultPage } from './types';

/**
 * Everything here is memory-only: the keys sit under `grading`, which `isPersistableGradingQuery` keeps out of the persisted
 * cache, and a page nobody uses is dropped after three minutes. `networkMode: 'online'` pauses a query while the phone is
 * offline, so a screen opened without a connection has nothing to show and says that it needs one.
 */
const MEMORY = { gcTime: GRADING_GC_MS, networkMode: 'online' } as const;

const retry = (count: number, error: unknown) => !isFeatureOff(error) && !isNothingHere(error) && count < 2;

/** Whether one of the schools offers results to this reader. Nothing is offered until the API answered so. */
export function useResultsOffered(schoolIds: readonly string[], reader: 'student' | 'guardian'): boolean {
  const results = useQueries({
    queries: schoolIds.map((schoolId) => ({
      queryKey: capabilitiesKey(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 5 * 60_000,
      retry: false,
      ...MEMORY,
    })),
  });
  return results.some((result) => offersResults(result.data, reader));
}

/** The published results of one child in one school, newest publication first (the API's order). */
export function useResults(schoolId: string, studentId: string | undefined) {
  const query = useInfiniteQuery({
    queryKey: resultsKey(schoolId, studentId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: FamilyResultPage, all) => nextGradingPage(last, all.length),
    queryFn: ({ pageParam }) => fetchResults(schoolId, studentId, pageParam),
    staleTime: 30_000,
    retry,
    ...MEMORY,
  });
  return { query, results: mergeResults(query.data?.pages) };
}

export function usePeriodGrades(schoolId: string, studentId: string | undefined) {
  return useQuery({ queryKey: periodGradesKey(schoolId, studentId), queryFn: () => fetchPeriodGrades(schoolId, studentId), staleTime: 30_000, retry, ...MEMORY });
}

export function usePeriodResults(schoolId: string, studentId: string | undefined) {
  return useQuery({ queryKey: periodResultsKey(schoolId, studentId), queryFn: () => fetchPeriodResults(schoolId, studentId), staleTime: 30_000, retry, ...MEMORY });
}

/** Pull to refresh: everything of grading starts again from the server. */
export function refreshGrading(client: QueryClient): Promise<void> {
  return client.invalidateQueries({ queryKey: [GRADING_ROOT] });
}
