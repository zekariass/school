"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { OWN_STALE_MS, TUTORING_GC_MS, fetchSavedTutors, saveTutor, tgk, unsaveTutor } from "@/lib/tutoring/queries";

/**
 * The tutors this adult has saved, newest first. Memory only (`TUTORING_GC_MS`), keyset paged; the saved screen shows it
 * with "Load more".
 */
export function useSavedTutors() {
  return useInfiniteQuery({
    queryKey: tgk.saved,
    queryFn: ({ pageParam }) => fetchSavedTutors(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
    gcTime: TUTORING_GC_MS,
    staleTime: OWN_STALE_MS,
    refetchOnWindowFocus: false,
    retry: false,
  });
}

/** Save or unsave one tutor (both idempotent). The list is read again afterwards; nothing is toasted or stored. */
export function useToggleSaved(tutorId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    gcTime: 0,
    mutationFn: (save: boolean) => (save ? saveTutor(tutorId) : unsaveTutor(tutorId)),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: tgk.saved }),
  });
}
