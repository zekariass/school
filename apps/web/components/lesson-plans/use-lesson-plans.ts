"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { useSchool } from "@/components/school/school-context";
import { mergePages, nextCursorOf, type PageLike } from "@/lib/feed/pages";
import {
  fetchAllTemplates,
  fetchCapabilities,
  fetchObjectives,
  fetchParentChoices,
  fetchPlan,
  fetchPlans,
  fetchReviewers,
  fetchRevision,
  fetchTemplates,
  LESSON_PLANS_GC_MS,
  lpk,
  searchResources,
  type ListFilters,
} from "@/lib/lesson-plans/queries";
import type { Level, PlanSummary } from "@/lib/lesson-plans/types";
import { fetchClasses, fetchPeriods, fetchStaff, fetchSubjects } from "@/lib/school/queries";
import { searchTextOf } from "@/lib/library/filters";
import { readAllPages } from "@/lib/timetable/lookups";

/** Everything read here is kept briefly (three minutes after the screen is left) and nowhere else. */
const base = { gcTime: LESSON_PLANS_GC_MS, retry: false, staleTime: 30_000 } as const;

export function useCapabilities() {
  const { school } = useSchool();
  return useQuery({ queryKey: lpk.capabilities(school.id), queryFn: () => fetchCapabilities(school.id), ...base });
}

/** The plans the API lists for a tab and its filters, keyset paged. */
export function usePlans(filters: ListFilters) {
  const { school } = useSchool();
  const result = useInfiniteQuery({
    queryKey: lpk.list(school.id, filters),
    queryFn: ({ pageParam }) => fetchPlans(school.id, filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: PageLike<PlanSummary>) => nextCursorOf(last),
    ...base,
  });
  const items = useMemo(() => mergePages(result.data?.pages), [result.data]);
  return { query: result, items };
}

/**
 * One plan. It is not re-read when the window gets the focus again: what a reviewer is reading must not change under them
 * (a decision names the revision, and the page says when a newer one arrived).
 */
export function usePlan(planId: string) {
  const { school } = useSchool();
  return useQuery({
    queryKey: lpk.plan(school.id, planId),
    queryFn: () => fetchPlan(school.id, planId),
    ...base,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
}

/** A submitted revision never changes. */
export function useRevision(planId: string, revision: number) {
  const { school } = useSchool();
  return useQuery({ queryKey: lpk.revision(school.id, planId, revision), queryFn: () => fetchRevision(school.id, planId, revision), ...base, staleTime: Infinity });
}

export function usePlanObjectives(planId: string) {
  const { school } = useSchool();
  return useQuery({ queryKey: lpk.objectives(school.id, planId), queryFn: () => fetchObjectives(school.id, planId), ...base });
}

export function useTemplates(level: Level) {
  const { school } = useSchool();
  return useQuery({ queryKey: lpk.templates(school.id, level), queryFn: () => fetchTemplates(school.id, level), ...base });
}

/** Every active format the school may use (the setup page; the formats are the API's, listed as they are). */
export function useAllTemplates() {
  const { school } = useSchool();
  return useQuery({ queryKey: lpk.allTemplates(school.id), queryFn: () => fetchAllTemplates(school.id), ...base });
}

export function useReviewers() {
  const { school } = useSchool();
  return useQuery({ queryKey: lpk.reviewers(school.id), queryFn: () => fetchReviewers(school.id), ...base });
}

/** Active staff for the "appoint a reviewer" picker: one search, at most 50 (the API decides who may be appointed). */
export function useStaffChoices(q: string) {
  const { school } = useSchool();
  return useQuery({
    queryKey: lpk.staff(school.id, q),
    queryFn: () => fetchStaff(school.id, { status: "ACTIVE", q }, undefined, 50),
    ...base,
  });
}

export function useParentChoices(level: Level | null, classId: string, subjectId: string) {
  const { school } = useSchool();
  return useQuery({
    queryKey: lpk.parents(school.id, level ?? "ANNUAL", classId, subjectId),
    queryFn: () => fetchParentChoices(school.id, level ?? "ANNUAL", classId, subjectId),
    enabled: level !== null && classId !== "" && subjectId !== "",
    ...base,
  });
}

/** The active classes the person teaches (`mine`) or every active class they may see. */
export function useClassChoices(mine: boolean) {
  const { school } = useSchool();
  return useQuery({
    queryKey: lpk.classes(school.id, mine),
    queryFn: () => readAllPages((cursor) => fetchClasses(school.id, { status: "ACTIVE", ...(mine ? { mine: true } : {}) }, cursor, 100)),
    ...base,
    staleTime: 60_000,
  });
}

export function useSubjects() {
  const { school } = useSchool();
  return useQuery({ queryKey: [...lpk.all, school.id, "subjects"], queryFn: () => fetchSubjects(school.id), ...base, staleTime: 60_000 });
}

export function usePeriods(yearId: string | undefined) {
  const { school } = useSchool();
  return useQuery({
    queryKey: [...lpk.all, school.id, "periods", yearId ?? ""],
    queryFn: () => fetchPeriods(school.id, yearId ?? ""),
    enabled: !!yearId,
    ...base,
    staleTime: 60_000,
  });
}

export function useResourceSearch(text: string) {
  const { school } = useSchool();
  const q = searchTextOf(text);
  const result = useQuery({
    queryKey: lpk.resourceSearch(school.id, q ?? ""),
    queryFn: () => searchResources(school.id, q ?? ""),
    enabled: q !== undefined,
    ...base,
  });
  return { query: result, searching: q !== undefined };
}
