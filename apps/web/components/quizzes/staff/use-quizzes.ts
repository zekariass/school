"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { nextCursorOf } from "@/lib/feed/pages";
import { QUIZ_GC_MS, QUIZ_SECRET_GC_MS, qzk } from "@/lib/quizzes/keys";
import { fetchAttempt, fetchAttempts, fetchQuiz, fetchQuizzes } from "@/lib/quizzes/staff/queries";
import type { QuizSummary } from "@/lib/quizzes/staff/types";

const base = { retry: false, staleTime: 20_000 } as const;

export function useQuizList(schoolId: string, classId: string) {
  const query = useInfiniteQuery({
    queryKey: qzk.list(schoolId, classId),
    queryFn: ({ pageParam }) => fetchQuizzes(schoolId, classId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: QUIZ_GC_MS,
    ...base,
  });
  const quizzes = useMemo<QuizSummary[]>(() => query.data?.pages.flatMap((page) => page.items ?? []) ?? [], [query.data]);
  return { query, quizzes };
}

/** A quiz with its answer keys: gone from the cache with the screen that shows it. */
export function useQuiz(schoolId: string, classId: string, quizId: string) {
  return useQuery({
    queryKey: qzk.detail(schoolId, classId, quizId),
    queryFn: () => fetchQuiz(schoolId, classId, quizId),
    gcTime: QUIZ_SECRET_GC_MS,
    refetchOnWindowFocus: false,
    ...base,
  });
}

export function useAttempts(schoolId: string, classId: string, quizId: string) {
  return useQuery({ queryKey: qzk.attempts(schoolId, classId, quizId), queryFn: () => fetchAttempts(schoolId, classId, quizId), gcTime: QUIZ_GC_MS, ...base });
}

/** One attempt with the keys. Not read again on focus: what a teacher is typing is compared with what was loaded. */
export function useAttempt(schoolId: string, classId: string, quizId: string, attemptId: string) {
  return useQuery({
    queryKey: qzk.attempt(schoolId, classId, quizId, attemptId),
    queryFn: () => fetchAttempt(schoolId, classId, quizId, attemptId),
    gcTime: QUIZ_SECRET_GC_MS,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    ...base,
  });
}
