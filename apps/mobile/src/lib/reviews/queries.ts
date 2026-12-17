import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { REVIEWS_GC_MS, nextReviewPage, rvk } from './keys';
import { fetchPublicReviews, fetchTutorReviews } from './requests';
import type { PublicReviewPage, TutorReviews } from './types';

const MEMORY = { gcTime: REVIEWS_GC_MS, networkMode: 'online', retry: false, refetchOnWindowFocus: false } as const;

/**
 * A tutor's published reviews, newest first, a page at a time. `enabled` is the profile's own `rating`: the API sends none below its
 * minimum or while reviews are off, and then nothing is asked at all.
 */
export const usePublicReviews = (tutorId: string | undefined, enabled: boolean) =>
  useInfiniteQuery({
    queryKey: rvk.profile(tutorId ?? ''),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: PublicReviewPage, all) => nextReviewPage(last, all.length),
    queryFn: ({ pageParam }) => fetchPublicReviews(tutorId!, pageParam),
    enabled: enabled && !!tutorId,
    ...MEMORY,
    staleTime: 60_000,
  });

/** The tutor's own reviews and the summary (how many, the average, whether families see them yet). */
export const useTutorReviews = () =>
  useInfiniteQuery({
    queryKey: rvk.tutor,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: TutorReviews, all) => nextReviewPage(last, all.length),
    queryFn: ({ pageParam }) => fetchTutorReviews(pageParam),
    ...MEMORY,
    staleTime: 30_000,
  });

/** One row of the tutor's reviews, asked to learn the summary's `reviewsEnabled` (the tab is offered only when it is true). */
export const useReviewsProbe = (enabled = true) =>
  useQuery({ queryKey: rvk.probe, queryFn: () => fetchTutorReviews(undefined, 1), enabled, ...MEMORY, staleTime: 5 * 60_000 });
