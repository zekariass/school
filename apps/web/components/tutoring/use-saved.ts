"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { OWN_STALE_MS, TUTORING_GC_MS, fetchSavedTutors, saveTutor, tgk, unsaveTutor } from "@/lib/tutoring/queries";

/** The API keeps at most this many saved tutors, 20 to a page: the list is read to its end and no further. */
const MAX_PAGES = 10;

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

/** The ids of the saved tutors read so far, and whether the list has been read to its end. Reads only: see `LoadAllSaved`. */
export function useSavedIds(): { ids: ReadonlySet<string>; ready: boolean } {
  const saved = useSavedTutors();
  const ids = new Set((saved.data?.pages ?? []).flatMap((page) => (page.items ?? []).flatMap((card) => (card.tutorId ? [card.tutorId] : []))));
  return { ids, ready: saved.isSuccess && !saved.hasNextPage };
}

/**
 * Reads the saved list to its end (at most 10 pages), once per screen: the cards carry no "saved" flag, so each heart learns its
 * state from this list. Rendered once by a screen with hearts (not by every heart, which would ask in the same breath).
 */
export function LoadAllSaved(): null {
  const { hasNextPage, isFetchingNextPage, fetchNextPage, data } = useSavedTutors();
  const pages = data?.pages.length ?? 0;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage && pages < MAX_PAGES) void fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage, pages]);
  return null;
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
