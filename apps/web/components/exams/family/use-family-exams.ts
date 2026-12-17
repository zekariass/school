"use client";

import { useInfiniteQuery, useQueries } from "@tanstack/react-query";
import { useMemo } from "react";
import { FAMILY_EXAM_GC_MS, familyExamKeys, fetchFamilyExams, type FamilyExamCard } from "@/lib/exams/family/queries";
import { nextCursorOf } from "@/lib/feed/pages";

/** A child's exams of one school, as the API sends them: no question, no solution, no code. */
export function useFamilyExamCards(schoolId: string, studentId: string) {
  const query = useInfiniteQuery({
    queryKey: familyExamKeys.cards(schoolId, studentId),
    queryFn: ({ pageParam }) => fetchFamilyExams(schoolId, studentId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: FAMILY_EXAM_GC_MS,
    retry: false,
  });
  const cards = useMemo<FamilyExamCard[]>(() => query.data?.pages.flatMap((page) => page.items ?? []) ?? [], [query.data]);
  return { query, cards };
}

/**
 * Whether the "Exams" pill is offered: only once one of the guardian's children has an exam in one of their schools (one item is
 * asked; the feature ships off, and a refusal or an empty list means no pill).
 */
export function useFamilyExamsAvailable(targets: readonly { schoolId: string; studentId: string }[]): boolean {
  const unique = [...new Map(targets.map((t) => [`${t.schoolId}:${t.studentId}`, t])).values()];
  const results = useQueries({
    queries: unique.map((target) => ({
      queryKey: familyExamKeys.any(target.schoolId, target.studentId),
      queryFn: () => fetchFamilyExams(target.schoolId, target.studentId, undefined, 1),
      staleTime: 5 * 60_000,
      gcTime: FAMILY_EXAM_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => (r.data?.items?.length ?? 0) > 0);
}
