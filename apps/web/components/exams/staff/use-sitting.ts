"use client";

import { useQuery } from "@tanstack/react-query";
import { useSaverIntervalFn } from "@/components/data-saver";
import { EXAM_SECRET_GC_MS, EXAM_STAFF_GC_MS, exk, STATUS_POLL_MS } from "@/lib/exams/staff/keys";
import { fetchAccommodations, fetchGradingQueue, fetchLiveStatus, fetchQuizExamCapabilities, fetchSitting, fetchTimeline } from "@/lib/exams/staff/sitting-queries";

const base = { retry: false, staleTime: 10_000 } as const;

/** What this person may do with exams and question banks on the quiz (all false where the school has no exams). */
export function useQuizExamCapabilities(schoolId: string, classId: string, quizId: string) {
  return useQuery({
    queryKey: exk.capabilities(schoolId, quizId),
    queryFn: () => fetchQuizExamCapabilities(schoolId, classId, quizId),
    gcTime: EXAM_STAFF_GC_MS,
    ...base,
  });
}

/** The quiz's sitting, asked for only when the capabilities say there is one. */
export function useSitting(schoolId: string, classId: string, quizId: string, enabled: boolean) {
  return useQuery({ queryKey: exk.sitting(schoolId, quizId), queryFn: () => fetchSitting(schoolId, classId, quizId), gcTime: EXAM_STAFF_GC_MS, enabled, ...base });
}

/** Where every student stands; asked again while the exam is open, and now and then while it waits to open. */
export function useLiveStatus(schoolId: string, classId: string, quizId: string) {
  const interval = useSaverIntervalFn((query: { state: { data?: { state: string } } }) =>
    query.state.data?.state === "OPEN" ? STATUS_POLL_MS : query.state.data?.state === "SCHEDULED" ? STATUS_POLL_MS * 4 : false,
  );
  return useQuery({
    queryKey: exk.status(schoolId, quizId),
    queryFn: () => fetchLiveStatus(schoolId, classId, quizId),
    gcTime: EXAM_STAFF_GC_MS,
    refetchInterval: interval,
    ...base,
  });
}

/** Extra time and its reason: sensitive, gone with the screen. */
export function useAccommodations(schoolId: string, classId: string, quizId: string, enabled: boolean) {
  return useQuery({
    queryKey: exk.accommodations(schoolId, quizId),
    queryFn: () => fetchAccommodations(schoolId, classId, quizId),
    gcTime: EXAM_SECRET_GC_MS,
    enabled,
    ...base,
  });
}

export function useTimeline(schoolId: string, classId: string, quizId: string, attemptId: string) {
  return useQuery({
    queryKey: exk.timeline(schoolId, quizId, attemptId),
    queryFn: () => fetchTimeline(schoolId, classId, quizId, attemptId),
    gcTime: EXAM_SECRET_GC_MS,
    ...base,
  });
}

export function useGradingQueue(schoolId: string, classId: string, quizId: string, enabled: boolean) {
  return useQuery({
    queryKey: exk.queue(schoolId, quizId),
    queryFn: () => fetchGradingQueue(schoolId, classId, quizId),
    gcTime: EXAM_STAFF_GC_MS,
    enabled,
    ...base,
  });
}
