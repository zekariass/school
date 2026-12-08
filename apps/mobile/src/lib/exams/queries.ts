import { useInfiniteQuery, useQueries } from '@tanstack/react-query';

import { isExamGone, isExamsOff } from './errors';
import { EXAM_CARDS_GC_MS, examCardsKey, examProbeKey, nextExamCardsPage } from './keys';
import { fetchExamCards } from './requests';
import type { ExamCard, ExamCardPage } from './types';

/** Everything is memory-only under the `exams` root and `networkMode: 'online'`: an exam needs a connection. */
const ONLINE = { networkMode: 'online' } as const;

/** A refusal (exams off, not a student here) does not get better by asking again. */
const retry = (count: number, error: unknown) => !isExamsOff(error) && !isExamGone(error) && count < 2;

export function useExamCards(schoolId: string) {
  const query = useInfiniteQuery({
    queryKey: examCardsKey(schoolId),
    enabled: !!schoolId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: ExamCardPage, all) => nextExamCardsPage(last, all.length),
    queryFn: ({ pageParam }) => fetchExamCards(schoolId, pageParam),
    staleTime: 10_000,
    gcTime: EXAM_CARDS_GC_MS,
    refetchOnMount: 'always',
    retry,
    ...ONLINE,
  });
  const seen = new Set<string>();
  const cards: ExamCard[] = [];
  for (const page of query.data?.pages ?? []) {
    for (const card of page.items) {
      if (seen.has(card.sittingId)) continue;
      seen.add(card.sittingId);
      cards.push(card);
    }
  }
  return { query, cards };
}

/**
 * Whether the home screen offers "Exams": one of the student's schools answered a one-item read of its exam list with at least
 * one exam. Exams off, no exam or a refusal offers nothing.
 */
export function useExamsOffered(schoolIds: readonly string[]): boolean {
  const results = useQueries({
    queries: schoolIds.map((schoolId) => ({
      queryKey: examProbeKey(schoolId),
      queryFn: async () => (await fetchExamCards(schoolId, undefined, 1)).items.length > 0,
      staleTime: 5 * 60_000,
      gcTime: EXAM_CARDS_GC_MS,
      retry: false,
      ...ONLINE,
    })),
  });
  return results.some((result) => result.data === true);
}
