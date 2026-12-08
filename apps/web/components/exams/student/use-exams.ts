"use client";

import { useInfiniteQuery, useQueries } from "@tanstack/react-query";
import { useMemo } from "react";
import { EXAM_GC_MS, examKeys, fetchExamCards } from "@/lib/exams/student/queries";
import type { ExamCard } from "@/lib/exams/student/types";
import { nextCursorOf } from "@/lib/feed/pages";

/** The student's exams of one school, without anything of their questions. */
export function useExamCards(schoolId: string) {
  const query = useInfiniteQuery({
    queryKey: examKeys.cards(schoolId),
    queryFn: ({ pageParam }) => fetchExamCards(schoolId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: EXAM_GC_MS,
    retry: false,
  });
  const cards = useMemo<ExamCard[]>(() => query.data?.pages.flatMap((page) => page.items ?? []) ?? [], [query.data]);
  return { query, cards };
}

/**
 * Whether the "Exams" link is offered: only once the exam list of one of the student's schools answered with an exam (the
 * feature ships off, and a school without exams answers nothing or refuses).
 */
export function useExamsAvailable(schoolIds: readonly string[]): boolean {
  const results = useQueries({
    queries: [...new Set(schoolIds)].map((schoolId) => ({
      queryKey: examKeys.probe(schoolId),
      queryFn: () => fetchExamCards(schoolId, undefined, 1),
      staleTime: 5 * 60_000,
      gcTime: EXAM_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess && (r.data.items?.length ?? 0) > 0);
}
