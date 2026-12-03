"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { nextCursorOf } from "@/lib/feed/pages";
import { QUIZ_GC_MS, QUIZ_SECRET_GC_MS, qzk } from "@/lib/quizzes/keys";
import { fetchPaper, fetchQuizCards, fetchReview } from "@/lib/quizzes/student/queries";
import type { QuizCard } from "@/lib/quizzes/student/types";

/** The student's quizzes of one school, in the API's order. */
export function useQuizCards(schoolId: string) {
  const query = useInfiniteQuery({
    queryKey: qzk.cards(schoolId),
    queryFn: ({ pageParam }) => fetchQuizCards(schoolId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: QUIZ_GC_MS,
    retry: false,
  });
  const cards = useMemo<QuizCard[]>(() => query.data?.pages.flatMap((page) => page.items ?? []) ?? [], [query.data]);
  return { query, cards };
}

/** The running attempt. Read again whenever the student comes back to the page: the server's clock may have moved on. */
export function usePaper(schoolId: string, quizId: string, attemptId: string) {
  return useQuery({
    queryKey: qzk.paper(schoolId, quizId, attemptId),
    queryFn: () => fetchPaper(schoolId, quizId, attemptId),
    gcTime: QUIZ_SECRET_GC_MS,
    refetchOnWindowFocus: "always",
    retry: false,
  });
}

/** What the API releases. Asked once per visit (each read is recorded), never on focus. */
export function useReview(schoolId: string, quizId: string) {
  return useQuery({
    queryKey: qzk.review(schoolId, quizId),
    queryFn: () => fetchReview(schoolId, quizId),
    gcTime: QUIZ_SECRET_GC_MS,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
  });
}
