import { useInfiniteQuery, useQueries, useQuery, type QueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';

import { useMe } from '@/lib/auth/use-me';
import { firstFound, useCandidateSchoolIds } from '@/lib/feed/queries';
import { flattenPages, type Pages } from '@/lib/feed/pages';
import { useSession } from '@/lib/session/session-provider';

import {
  CAPABILITIES_STALE_MS,
  LESSON_PLANS_GC_MS,
  LESSON_PLANS_ROOT,
  LESSON_PLANS_STALE_MS,
  capabilitiesKey,
  listKey,
  nextLessonPlanPage,
  planKey,
} from './keys';
import { offersLessonPlans } from './model';
import { fetchCapabilities, fetchPlan, fetchPlans } from './requests';
import type { LessonPlan, LessonPlanCapabilities, LessonPlanPage, LessonPlanSummary, PlansScope } from './types';

/**
 * Everything here is memory-only: the keys sit under `lesson-plans`, which `isPersistableLessonPlanQuery` keeps out of the
 * persisted cache, and a plan nobody looks at is dropped after three minutes. `networkMode: 'online'` pauses a query while the
 * phone is offline, so a screen opened without a connection has nothing to show and says that it needs one (there is no old copy).
 */
const MEMORY = { gcTime: LESSON_PLANS_GC_MS, networkMode: 'online', retry: false } as const;

/** Only a real signed-in account has lesson plans (not the developer preview, which has no tokens). */
function useEnabled(): boolean {
  const { status, preview } = useSession();
  return status === 'signedIn' && !preview;
}

export interface PlanSchool {
  id: string;
  name: string;
  capabilities: LessonPlanCapabilities;
}

/**
 * The person's schools where lesson plans are on and the phone offers something: the memberships (`GET /me`) asked for each
 * school's capabilities (shared with every screen that asks the same school). A school that answers an error, or whose feature
 * is off (the default), is not offered at all.
 */
export function useLessonPlanSchools(): { schools: PlanSchool[]; pending: boolean } {
  const enabled = useEnabled();
  const me = useMe();
  const candidates = useMemo(() => {
    const seen = new Map<string, string>();
    for (const membership of me.data?.memberships ?? []) if (!seen.has(membership.schoolId)) seen.set(membership.schoolId, membership.schoolName ?? '');
    return [...seen].map(([id, name]) => ({ id, name }));
  }, [me.data]);
  const results = useQueries({
    queries: candidates.map((school) => ({
      queryKey: capabilitiesKey(school.id),
      enabled,
      queryFn: () => fetchCapabilities(school.id),
      staleTime: CAPABILITIES_STALE_MS,
      ...MEMORY,
    })),
  });
  const schools: PlanSchool[] = [];
  candidates.forEach((school, index) => {
    const caps = results[index]?.data;
    if (caps && offersLessonPlans(caps)) schools.push({ ...school, capabilities: caps });
  });
  return { schools, pending: me.isPending || results.some((result) => result.isPending && result.fetchStatus !== 'idle') };
}

/** One school's list for a scope, exactly as the API answers (keyset paged, bounded). */
export function usePlans(schoolId: string | undefined, scope: PlansScope) {
  const enabled = useEnabled();
  const query = useInfiniteQuery({
    queryKey: listKey(schoolId ?? '', scope),
    enabled: enabled && !!schoolId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: LessonPlanPage, all) => nextLessonPlanPage(last, all.length),
    queryFn: ({ pageParam }) => fetchPlans(schoolId!, scope, pageParam),
    staleTime: LESSON_PLANS_STALE_MS,
    ...MEMORY,
  });
  return { query, plans: flattenPages(query.data as Pages<LessonPlanSummary> | undefined) };
}

/**
 * One plan. It is not re-read when the app comes back to the front: what a reviewer is reading must not change under them (a
 * decision names the revision they read).
 */
export function usePlan(schoolId: string | undefined, planId: string | undefined) {
  const enabled = useEnabled();
  return useQuery({
    queryKey: planKey(schoolId ?? '', planId ?? ''),
    enabled: enabled && !!schoolId && !!planId,
    queryFn: () => fetchPlan(schoolId!, planId!),
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    ...MEMORY,
  });
}

/** A plan by id alone (a notification may name no school): asks the caller's schools in turn. `null` when none has it. */
export function usePlanAnywhere(planId: string | undefined, hint?: string | null, enabled = true) {
  const signedIn = useEnabled();
  const { ids, ready } = useCandidateSchoolIds(hint);
  return useQuery({
    queryKey: [LESSON_PLANS_ROOT, 'plan-any', planId ?? '', ids.join(',')],
    enabled: signedIn && enabled && !!planId && ready,
    queryFn: () => firstFound(ids, (schoolId) => fetchPlan(schoolId, planId!)),
    staleTime: Infinity,
    refetchOnWindowFocus: false,
    ...MEMORY,
  });
}

/**
 * Takes the API's answer as the plan everywhere: its own query is replaced, and the lists (whose rows carry the status and the
 * revision) start again from the server.
 */
export function replacePlan(queryClient: QueryClient, schoolId: string, plan: LessonPlan): Promise<void> {
  queryClient.setQueryData(planKey(schoolId, plan.plan.id), plan);
  return queryClient.invalidateQueries({ queryKey: [LESSON_PLANS_ROOT, 'list', schoolId] });
}
