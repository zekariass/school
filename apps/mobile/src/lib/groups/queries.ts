import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { getDataSaver } from '@/lib/data-saver/state';
import { scaledInterval } from '@/lib/data-saver/rules';

import { placesAreOff } from './places';
import { clearGroupsOff, groupsKnownOff, noteGroupsOff } from './availability';
import { GROUP_CHECK_MS, GROUP_POLL_MS, GROUPS_GC_MS, GROUPS_PAGE, GROUPS_STALE_MS, gk, nextGroupPage } from './keys';
import { fetchEnrolment, fetchEnrolments, fetchGroupClass, fetchGroupReceipt, fetchMyClasses, fetchMySection, fetchPlace, fetchPlaces, searchGroupClasses } from './requests';
import { expiredNeedsWatch, groupPayStepOf, isGroupsDisabled, sectionNeedsRefresh, sessionsNeedRefresh } from './rules';
import type { EnrolmentScope, GroupClassPage, GroupEnrolment, GroupEnrolmentPage, GroupPlace, GroupPlacePage, GroupSearchParams, SectionMine } from './types';

const MEMORY = { gcTime: GROUPS_GC_MS, networkMode: 'online', retry: false } as const;
/** The API counts searches and class reads per person: nothing here repeats one on its own. */
const COUNTED = { ...MEMORY, staleTime: GROUPS_STALE_MS, refetchOnWindowFocus: false, refetchOnReconnect: false } as const;

/** Runs a call and remembers (for ten minutes) that the API said group classes are off, so no probe asks again soon. */
async function noting<T>(call: () => Promise<T>): Promise<T> {
  try {
    const answer = await call();
    clearGroupsOff();
    return answer;
  } catch (error) {
    if (isGroupsDisabled(error)) noteGroupsOff(Date.now());
    throw error;
  }
}

/** One page of the class search. Asked for with a button or a chip, never on its own (the API counts searches). */
export const useGroupSearch = (params: GroupSearchParams, limit: number | undefined, enabled = true) =>
  useInfiniteQuery({
    queryKey: gk.search(params),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: GroupClassPage, all) => nextGroupPage(last, all.length),
    queryFn: ({ pageParam }) => noting(() => searchGroupClasses(params, pageParam, Math.min(limit ?? GROUPS_PAGE, GROUPS_PAGE))),
    enabled,
    ...COUNTED,
    retryOnMount: false,
  });

export const useGroupClass = (classId: string | undefined) =>
  useQuery({ queryKey: gk.classOne(classId ?? ''), queryFn: () => noting(() => fetchGroupClass(classId!)), enabled: !!classId, ...COUNTED });

/** The family's enrolments of one scope, a page at a time. */
export const useEnrolments = (scope: EnrolmentScope) =>
  useInfiniteQuery({
    queryKey: gk.enrolments(scope),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: GroupEnrolmentPage, all) => nextGroupPage(last, all.length),
    queryFn: ({ pageParam }) => noting(() => fetchEnrolments(scope, pageParam)),
    ...MEMORY,
    staleTime: 15_000,
    refetchOnWindowFocus: false,
  });

/** The first page of the family's upcoming enrolments, read when a refused hold says a place already exists (to link to it). */
export const useFirstUpcomingEnrolments = (enabled: boolean) =>
  useQuery({ queryKey: [...gk.enrolments('UPCOMING'), 'first'], queryFn: () => noting(() => fetchEnrolments('UPCOMING', undefined)), enabled, ...MEMORY, staleTime: 15_000, refetchOnWindowFocus: false });

/**
 * One enrolment of the family. While it is held the screen reads it again every 30 s (every 5 s once the countdown reached zero, until
 * the API says what became of it) and, while a session's join window is about to open, so the pay step, Join and Watch follow the
 * server and never the phone's clock. Both intervals are doubled by the data saver.
 */
export const useEnrolment = (enrolmentId: string | undefined, enabled = true) =>
  useQuery({
    queryKey: gk.enrolment(enrolmentId ?? ''),
    queryFn: () => noting(() => fetchEnrolment(enrolmentId!)),
    enabled: enabled && !!enrolmentId,
    ...MEMORY,
    staleTime: 15_000,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => {
      const enrolment = query.state.data as GroupEnrolment | undefined;
      if (!enrolment) return false;
      if (sessionsNeedRefresh(enrolment.sessions, Date.now()) || expiredNeedsWatch(enrolment, Date.now())) return scaledInterval(GROUP_POLL_MS, getDataSaver());
      if (enrolment.status !== 'HELD') return false;
      return scaledInterval(groupPayStepOf(enrolment, Date.now()) === 'checking' ? GROUP_CHECK_MS : GROUP_POLL_MS, getDataSaver());
    },
  });

/**
 * The family's requests and places in HOME classes of one scope (M47d), a page at a time. The answer is 403 while home tutorials are off:
 * the list then says nothing and the switch does not offer the page.
 */
export const usePlaces = (scope: EnrolmentScope, enabled = true) =>
  useInfiniteQuery({
    queryKey: gk.places(scope),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: GroupPlacePage, all) => nextGroupPage(last, all.length),
    queryFn: ({ pageParam }) => fetchPlaces(scope, pageParam),
    enabled,
    ...MEMORY,
    staleTime: 15_000,
    refetchOnWindowFocus: false,
    retryOnMount: false,
  });

/** The first page of the family's upcoming places, read when a refused request says one exists already (to link to it). */
export const useFirstUpcomingPlaces = (enabled: boolean) =>
  useQuery({ queryKey: [...gk.places('UPCOMING'), 'first'], queryFn: () => fetchPlaces('UPCOMING', undefined), enabled, ...MEMORY, staleTime: 15_000, refetchOnWindowFocus: false });

/**
 * One place of the family. A request that waits for the tutor is read again every 30 s (doubled by the data saver) so the answer shows
 * without a pull; nothing else is polled. The venue is never part of it (it is read on demand, `lib/groups/venue.ts`).
 */
export const usePlace = (placeId: string | undefined) =>
  useQuery({
    queryKey: gk.place(placeId ?? ''),
    queryFn: () => fetchPlace(placeId!),
    enabled: !!placeId,
    ...MEMORY,
    staleTime: 15_000,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => ((query.state.data as GroupPlace | undefined)?.status === 'REQUESTED' ? scaledInterval(GROUP_POLL_MS, getDataSaver()) : false),
  });

/** The receipt of a paid enrolment: read when its screen opens, kept in memory for the usual three minutes. */
export const useGroupReceipt = (enrolmentId: string | undefined) =>
  useQuery({ queryKey: gk.receipt(enrolmentId ?? ''), queryFn: () => fetchGroupReceipt(enrolmentId!), enabled: !!enrolmentId, ...MEMORY, staleTime: 0, refetchOnWindowFocus: false });

/**
 * Whether the family has any group enrolment at all (one row of each scope, asked once): the switch of My lessons offers the group page
 * only then. Once the API said group classes are off (or the family has none) nothing asks again on every mount.
 */
export function useHasGroupEnrolments(enabled: boolean) {
  return useQuery({
    queryKey: gk.probe,
    queryFn: () =>
      noting(async () => {
        const upcoming = await fetchEnrolments('UPCOMING', undefined, 1);
        if (upcoming.items.length > 0) return true;
        if ((await fetchEnrolments('PAST', undefined, 1)).items.length > 0) return true;
        // M47d: a request or a place in a class at a home is a group class too (the answer is a refusal while home tutorials are off: then there is none).
        try {
          if ((await fetchPlaces('UPCOMING', undefined, 1)).items.length > 0) return true;
          return (await fetchPlaces('PAST', undefined, 1)).items.length > 0;
        } catch (error) {
          // Only "home tutorials are off" (a refusal) means none; a network failure is not an answer and is left to the probe's own failure.
          if (placesAreOff(error)) return false;
          throw error;
        }
      }),
    enabled: enabled && !groupsKnownOff(),
    ...MEMORY,
    staleTime: GROUPS_STALE_MS,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    retryOnMount: false,
  });
}

// --- the tutor ------------------------------------------------------------------------------------------------------------------------------

/** The tutor's own classes. A 403 `tutoring.group_classes_disabled` keeps the tab away and is remembered, so no screen asks again soon. */
export const useMyClasses = (enabled = true) =>
  useQuery({ queryKey: gk.mine, queryFn: () => noting(fetchMyClasses), enabled: enabled && !groupsKnownOff(), ...MEMORY, staleTime: 30_000, refetchOnWindowFocus: false, retryOnMount: false });

/** One weekly time of the tutor: read again while a class window is about to open, so Start follows the API. */
export const useMySection = (sectionId: string | undefined) =>
  useQuery({
    queryKey: gk.mySection(sectionId ?? ''),
    queryFn: () => noting(() => fetchMySection(sectionId!)),
    enabled: !!sectionId,
    ...MEMORY,
    staleTime: 15_000,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => {
      const section = query.state.data as SectionMine | undefined;
      return section && sectionNeedsRefresh(section.sessions, Date.now()) ? scaledInterval(GROUP_POLL_MS, getDataSaver()) : false;
    },
  });
