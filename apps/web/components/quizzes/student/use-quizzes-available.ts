"use client";

import { useQueries } from "@tanstack/react-query";
import { fetchCapabilities, gk, GRADING_GC_MS } from "@/lib/grading/queries";

/**
 * Whether the student has quizzes to be offered: quizzes are part of grading, so the answer is the grading capabilities of
 * the student's schools (the same cached read as the "Results" link). Nothing is offered until the API says so.
 */
export function useQuizzesAvailable(schoolIds: readonly string[]): boolean {
  const results = useQueries({
    queries: [...new Set(schoolIds)].map((schoolId) => ({
      queryKey: gk.capabilities(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 5 * 60_000,
      gcTime: GRADING_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess && r.data.enabled && r.data.student);
}
