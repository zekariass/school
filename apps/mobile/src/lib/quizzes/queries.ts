import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { isRefused } from './errors';
import { QUIZZES_ROOT, QUIZ_CARDS_GC_MS, QUIZ_SCREEN_GC_MS, cardsKey, nextCardsPage, paperKey, reviewKey } from './keys';
import { fetchPaper, fetchQuizCards, fetchReview } from './requests';
import type { PaperAttempt, QuizCard, QuizCardPage } from './types';

/**
 * Everything is memory-only under the `quizzes` root and `networkMode: 'online'`: a quiz needs a connection and the screens say
 * so. The paper and the review are dropped as soon as their screen closes.
 */
const ONLINE = { networkMode: 'online' } as const;

const retry = (count: number, error: unknown) => !isRefused(error) && count < 2;

export function useQuizCards(schoolId: string, studentId?: string) {
  const query = useInfiniteQuery({
    queryKey: cardsKey(schoolId, studentId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: QuizCardPage, all) => nextCardsPage(last, all.length),
    queryFn: ({ pageParam }) => fetchQuizCards(schoolId, pageParam, studentId),
    staleTime: 10_000,
    gcTime: QUIZ_CARDS_GC_MS,
    refetchOnMount: 'always',
    retry,
    ...ONLINE,
  });
  const seen = new Set<string>();
  const cards: QuizCard[] = [];
  for (const page of query.data?.pages ?? []) {
    for (const card of page.items) {
      if (seen.has(card.quizId)) continue;
      seen.add(card.quizId);
      cards.push(card);
    }
  }
  return { query, cards };
}

/** An answer of the attempt with the moment it arrived on the monotonic clock (the countdown runs from the server's values). */
export interface ReceivedPaper {
  attempt: PaperAttempt;
  receivedAt: number;
}

export const received = (attempt: PaperAttempt): ReceivedPaper => ({ attempt, receivedAt: performance.now() });

/**
 * The attempt. It is asked again when the app comes back to the front and when the phone is online again (the clock of a
 * sleeping phone may stand still, so the server's clock is taken afresh), and every `pollMs` while time is up and the API has
 * not yet ended it.
 */
export function usePaper(schoolId: string, quizId: string, attemptId: string, pollMs: number | false) {
  return useQuery({
    queryKey: paperKey(schoolId, quizId, attemptId),
    enabled: !!schoolId && !!quizId && !!attemptId,
    queryFn: async () => received(await fetchPaper(schoolId, quizId, attemptId)),
    staleTime: 0,
    gcTime: QUIZ_SCREEN_GC_MS,
    refetchInterval: (query) => (query.state.data?.attempt.status === 'IN_PROGRESS' ? pollMs : false),
    retry,
    ...ONLINE,
  });
}

/** The released review: one read per visit (the API records each), never repeated by focus or reconnect. */
export function useReview(schoolId: string, quizId: string, studentId?: string) {
  return useQuery({
    queryKey: reviewKey(schoolId, quizId, studentId),
    enabled: !!schoolId && !!quizId,
    queryFn: () => fetchReview(schoolId, quizId, studentId),
    staleTime: Infinity,
    gcTime: QUIZ_SCREEN_GC_MS,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retry: false,
    ...ONLINE,
  });
}

export const quizzesRoot = [QUIZZES_ROOT] as const;
