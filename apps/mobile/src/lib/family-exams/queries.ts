import { useInfiniteQuery, useQueries } from '@tanstack/react-query';

import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';
import { EXAM_CARDS_GC_MS, EXAM_CARDS_MAX_PAGES, EXAM_CARDS_PAGE_SIZE } from '@/lib/exams/keys';

import { isRefused } from './errors';
import { familyExamsKey, familyExamsProbeKey } from './keys';
import type { FamilyExamPage } from './model';

/**
 * A guardian's one read of a child's exams: `GET /schools/{schoolId}/exams/family?studentId=`. The list (titles, times, states,
 * two flags) is children's data: it lives in memory only, under the existing `exams` root (kept out of the persisted cache by
 * `isPersistableExamQuery`), for a few minutes, and asks for a connection.
 */
export const fetchChildExams = (schoolId: string, studentId: string, cursor?: string, limit: number = EXAM_CARDS_PAGE_SIZE): Promise<FamilyExamPage> =>
  request(async () =>
    unwrap(await api.GET('/api/v1/schools/{schoolId}/exams/family', { params: { path: { schoolId }, query: { studentId, limit, ...(cursor ? { cursor } : {}) } } })),
  );

const ONLINE = { networkMode: 'online' } as const;

/** A refusal (exams off, no link that allows it) does not get better by asking again. */
const retry = (count: number, error: unknown) => !isRefused(error) && count < 2;

export function useChildExamCards(schoolId: string, studentId: string) {
  const query = useInfiniteQuery({
    queryKey: familyExamsKey(schoolId, studentId),
    enabled: !!schoolId && !!studentId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: FamilyExamPage, all) => (all.length >= EXAM_CARDS_MAX_PAGES ? undefined : last.nextCursor || undefined),
    queryFn: ({ pageParam }) => fetchChildExams(schoolId, studentId, pageParam),
    staleTime: 10_000,
    gcTime: EXAM_CARDS_GC_MS,
    refetchOnMount: 'always',
    retry,
    ...ONLINE,
  });
  const seen = new Set<string>();
  const cards = [];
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
 * Whether a child's page offers "Exams": the link allows academics and one of the child's schools answered a one-item read of
 * the list with an exam. Exams off, none scheduled or a refusal offers nothing.
 */
export function useChildExamsOffered(child: { studentId: string; permissions: { canViewAcademics: boolean }; schools: readonly { schoolId: string; status?: string }[] } | undefined): boolean {
  const schools = child?.permissions.canViewAcademics ? child.schools.filter((school) => school.status !== 'TRANSFERRED') : [];
  const results = useQueries({
    queries: schools.map((school) => ({
      queryKey: familyExamsProbeKey(school.schoolId, child!.studentId),
      queryFn: async () => (await fetchChildExams(school.schoolId, child!.studentId, undefined, 1)).items.length > 0,
      staleTime: 5 * 60_000,
      gcTime: EXAM_CARDS_GC_MS,
      retry: false,
      ...ONLINE,
    })),
  });
  return results.some((result) => result.data === true);
}
