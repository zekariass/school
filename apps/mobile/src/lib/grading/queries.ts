import { useInfiniteQuery, useQueries, useQuery, type QueryClient } from '@tanstack/react-query';

import { mergeResults, offersResults } from './family';
import {
  GRADING_GC_MS,
  GRADING_ROOT,
  assessmentResultsKey,
  assessmentsKey,
  capabilitiesKey,
  classProbeKey,
  nextGradingPage,
  periodGradesKey,
  periodResultsKey,
  resultsKey,
  rubricKey,
} from './keys';
import {
  fetchAssessmentResults,
  fetchAssessments,
  fetchCapabilities,
  fetchPeriodGrades,
  fetchPeriodResults,
  fetchResults,
  fetchRubric,
} from './requests';
import { isFeatureOff, isNothingHere } from './state';
import type { Assessment, AssessmentPage, AssessmentStatus, FamilyResultPage } from './types';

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

/**
 * Whether the class page offers marks: the API answered a one-assessment read for this person. Grading switched off, an
 * assistant or a class the person does not grade answer 403 or 404, and nothing is offered.
 */
export function useCanGradeClass(target: { schoolId: string; classId: string } | null): boolean {
  const query = useQuery({
    queryKey: classProbeKey(target?.schoolId ?? '', target?.classId ?? ''),
    enabled: !!target,
    queryFn: async () => {
      await fetchAssessments(target!.schoolId, target!.classId, null, undefined, 1);
      return true;
    },
    staleTime: 5 * 60_000,
    retry: false,
    ...MEMORY,
  });
  return query.data === true;
}

/** The assessments of a class that the person may read, newest first (the API's order), optionally of one status. */
export function useAssessments(schoolId: string, classId: string, status: AssessmentStatus | null) {
  const query = useInfiniteQuery({
    queryKey: assessmentsKey(schoolId, classId, status),
    enabled: !!schoolId && !!classId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: AssessmentPage, all) => nextGradingPage(last, all.length),
    queryFn: ({ pageParam }) => fetchAssessments(schoolId, classId, status, pageParam),
    staleTime: 15_000,
    retry,
    ...MEMORY,
  });
  const seen = new Set<string>();
  const assessments: Assessment[] = [];
  for (const page of query.data?.pages ?? []) {
    for (const item of page.items) {
      if (seen.has(item.id)) continue;
      seen.add(item.id);
      assessments.push(item);
    }
  }
  return { query, assessments };
}

export function useAssessmentResults(schoolId: string, classId: string, assessmentId: string) {
  return useQuery({
    queryKey: assessmentResultsKey(schoolId, classId, assessmentId),
    enabled: !!schoolId && !!classId && !!assessmentId,
    queryFn: () => fetchAssessmentResults(schoolId, classId, assessmentId),
    staleTime: 15_000,
    retry,
    ...MEMORY,
  });
}

export function useRubric(schoolId: string, rubricId: string | undefined) {
  return useQuery({
    queryKey: rubricKey(schoolId, rubricId ?? ''),
    enabled: !!rubricId,
    queryFn: () => fetchRubric(schoolId, rubricId!),
    staleTime: 60_000,
    retry,
    ...MEMORY,
  });
}

/** Pull to refresh: everything of grading starts again from the server. */
export function refreshGrading(client: QueryClient): Promise<void> {
  return client.invalidateQueries({ queryKey: [GRADING_ROOT] });
}
