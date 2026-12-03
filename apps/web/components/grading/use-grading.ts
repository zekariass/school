"use client";

import { useInfiniteQuery, useQueries, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { mergePages, nextCursorOf, type PageLike } from "@/lib/feed/pages";
import {
  fetchAssessmentResults,
  fetchAssessments,
  fetchAmendments,
  fetchCapabilities,
  fetchFamilyPeriodGrades,
  fetchFamilyPeriodResults,
  fetchFamilyResults,
  fetchGradebook,
  fetchMarklist,
  fetchMarklists,
  fetchObjectives,
  fetchPeriodGrades,
  fetchPeriodResults,
  fetchPlans,
  fetchRubrics,
  fetchSchemes,
  fetchStatistics,
  gk,
  GRADING_GC_MS,
} from "@/lib/grading/queries";
import { mergeResults } from "@/lib/grading/family";
import { tabAvailable } from "@/lib/grading/view";
import type { Assessment, AssessmentStatus } from "@/lib/grading/types";

const base = { gcTime: GRADING_GC_MS, retry: false, staleTime: 20_000 } as const;

/** The class's assessments, keyset paged, merged with duplicates dropped. */
export function useAssessments(schoolId: string, classId: string, status?: AssessmentStatus) {
  const query = useInfiniteQuery({
    queryKey: gk.assessments(schoolId, classId, status ?? "all"),
    queryFn: ({ pageParam }) => fetchAssessments(schoolId, classId, status, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Assessment>),
    ...base,
  });
  const items = useMemo(() => mergePages<Assessment>(query.data?.pages), [query.data]);
  return { query, items };
}

/**
 * Whether the class page offers the Grades tab: the first page of the class's assessments is asked once (the same query the
 * tab uses) and the tab is shown unless the API says the school has not turned grading on (a 403 `grading.feature_disabled`).
 * While the answer is not in, the tab is not shown. It lives here so the page can ask without loading the tab itself.
 */
export function useGradesTab(schoolId: string, classId: string): boolean {
  const { query } = useAssessments(schoolId, classId);
  return tabAvailable(query);
}

/**
 * The grid of the class for one subject and period (a subject teacher sees only their own subjects). It is not refetched on window
 * focus: what a teacher is typing is compared against it, and a changed answer is for the screen to decide (`GradebookGrid`).
 */
export function useGradebook(schoolId: string, classId: string, subjectId: string, periodId: string, enabled = true) {
  return useQuery({
    queryKey: gk.gradebook(schoolId, classId, subjectId, periodId),
    queryFn: () => fetchGradebook(schoolId, classId, subjectId, periodId),
    enabled,
    ...base,
    refetchOnWindowFocus: false,
  });
}

/** One assessment with the results of every active student (the rubric picker and the "who is marked" counts). */
export function useAssessmentResults(schoolId: string, classId: string, assessmentId: string | null) {
  return useQuery({
    queryKey: gk.assessmentResults(schoolId, classId, assessmentId ?? "none"),
    queryFn: () => fetchAssessmentResults(schoolId, classId, assessmentId!),
    enabled: !!assessmentId,
    ...base,
    refetchOnWindowFocus: false,
  });
}

export function usePeriodGrades(schoolId: string, classId: string, subjectId: string, periodId: string) {
  return useQuery({
    queryKey: gk.periodGrades(schoolId, classId, subjectId, periodId),
    queryFn: () => fetchPeriodGrades(schoolId, classId, subjectId, periodId),
    enabled: !!subjectId && !!periodId,
    ...base,
  });
}

export function useAssessmentObjectives(schoolId: string, classId: string, assessmentId: string) {
  return useQuery({ queryKey: gk.objectives(schoolId, classId, assessmentId), queryFn: () => fetchObjectives(schoolId, classId, assessmentId), ...base });
}

export function useSchemes(schoolId: string, enabled = true) {
  return useQuery({ queryKey: gk.schemes(schoolId), queryFn: () => fetchSchemes(schoolId), enabled, ...base });
}

export function useRubrics(schoolId: string, enabled = true) {
  return useQuery({ queryKey: gk.rubrics(schoolId), queryFn: () => fetchRubrics(schoolId), enabled, ...base });
}

/** What the caller may do with grading in the school (menus only: the API decides again on every call). */
export function useGradingCapabilities(schoolId: string, enabled = true) {
  return useQuery({ queryKey: gk.capabilities(schoolId), queryFn: () => fetchCapabilities(schoolId), enabled, ...base, staleTime: 60_000 });
}

/** The published results of one child (or the student's own when `studentId` is undefined), newest publication first. */
export function useFamilyResults(schoolId: string, studentId: string | undefined) {
  const query = useInfiniteQuery({
    queryKey: gk.familyResults(schoolId, studentId ?? "self"),
    queryFn: ({ pageParam }) => fetchFamilyResults(schoolId, studentId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    ...base,
  });
  const results = useMemo(() => mergeResults(query.data?.pages), [query.data]);
  return { query, results };
}

export function useFamilyPeriodGrades(schoolId: string, studentId: string | undefined) {
  return useQuery({ queryKey: gk.familyPeriods(schoolId, studentId ?? "self"), queryFn: () => fetchFamilyPeriodGrades(schoolId, studentId), ...base });
}

/**
 * Whether any of these schools has grading on for the person (student or guardian): one small read of the capabilities each,
 * asked of the API (a school without the feature says `enabled: false`; a stranger gets 404). Used by the navigation to offer
 * the "Results" link only where it leads somewhere; while the answers are not in, nothing is offered.
 */
export function useResultsAvailable(schoolIds: readonly string[]): boolean {
  const results = useQueries({
    queries: [...new Set(schoolIds)].map((schoolId) => ({
      queryKey: gk.capabilities(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 5 * 60_000,
      gcTime: GRADING_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess && r.data.enabled && (r.data.student || r.data.guardian));
}

/** The plan of one subject and period (at most one), for the people who may read the subject. */
export function usePlans(schoolId: string, classId: string, subjectId: string, periodId: string) {
  return useQuery({
    queryKey: gk.plans(schoolId, classId, subjectId, periodId),
    queryFn: () => fetchPlans(schoolId, classId, subjectId, periodId),
    enabled: !!subjectId && !!periodId,
    ...base,
  });
}

/** The marklist of one subject and period, if one was opened. */
export function useMarklists(schoolId: string, classId: string, subjectId: string, periodId: string) {
  return useQuery({
    queryKey: gk.marklists(schoolId, classId, subjectId, periodId),
    queryFn: () => fetchMarklists(schoolId, classId, subjectId, periodId),
    enabled: !!subjectId && !!periodId,
    ...base,
  });
}

export function useMarklistSheet(schoolId: string, classId: string, marklistId: string) {
  return useQuery({ queryKey: gk.marklist(schoolId, classId, marklistId), queryFn: () => fetchMarklist(schoolId, classId, marklistId), ...base });
}

export function useStatistics(schoolId: string, classId: string, marklistId: string) {
  return useQuery({ queryKey: gk.statistics(schoolId, classId, marklistId), queryFn: () => fetchStatistics(schoolId, classId, marklistId), ...base });
}

export function useAmendments(schoolId: string, classId: string, marklistId: string) {
  return useQuery({ queryKey: gk.amendments(schoolId, classId, marklistId), queryFn: () => fetchAmendments(schoolId, classId, marklistId), ...base });
}

export function useClassPeriodResults(schoolId: string, classId: string, periodId: string) {
  return useQuery({
    queryKey: gk.periodResults(schoolId, classId, periodId),
    queryFn: () => fetchPeriodResults(schoolId, classId, periodId),
    enabled: !!periodId,
    ...base,
  });
}

/** The published period results of one child (or the student's own): never a list of a class. */
export function useFamilyPeriodResults(schoolId: string, studentId: string | undefined) {
  return useQuery({
    queryKey: gk.familyPeriodResults(schoolId, studentId ?? "self"),
    queryFn: () => fetchFamilyPeriodResults(schoolId, studentId),
    ...base,
  });
}
