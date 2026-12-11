import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import { getDataSaver } from '@/lib/data-saver/state';
import { scaledInterval } from '@/lib/data-saver/rules';
import { TUTORING_GC_MS } from '@/lib/tutoring/keys';

import { HOME_POLL_MS, HOME_STALE_MS, hk, nextHomePage } from './keys';
import { fetchFamilyRequest, fetchFamilyRequests, fetchTutorRequest, fetchTutorRequests } from './requests';
import type { FamilyRequestPage, HomeStatus, TutorRequestPage } from './types';

/** Memory only, briefly (`TUTORING_GC_MS`), never retried behind the person's back. */
const MEMORY = { gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false } as const;

const waiting = (status: string | undefined): boolean => status === 'REQUESTED' || status === 'PROPOSED';

/** The family's requests of one status (or all), a page at a time. */
export const useFamilyRequests = (status: HomeStatus | undefined) =>
  useInfiniteQuery({
    queryKey: hk.familyList(status),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: FamilyRequestPage, all) => nextHomePage(last, all.length),
    queryFn: ({ pageParam }) => fetchFamilyRequests(status, pageParam),
    ...MEMORY,
    staleTime: HOME_STALE_MS,
    refetchOnWindowFocus: false,
  });

/** Whether the family has any home request at all: one row of the first page, read once (the switch of My lessons shows from it). */
export const useHasFamilyRequests = (enabled: boolean) =>
  useQuery({ queryKey: hk.familyProbe, queryFn: () => fetchFamilyRequests(undefined, undefined, 1).then((page) => page.items.length > 0), enabled, ...MEMORY, staleTime: 60_000, refetchOnWindowFocus: false });

/** One request of the family; read again every minute while somebody has to answer it (doubled with the data saver). */
export const useFamilyRequest = (requestId: string | undefined) =>
  useQuery({
    queryKey: hk.familyOne(requestId ?? ''),
    queryFn: () => fetchFamilyRequest(requestId!),
    enabled: !!requestId,
    ...MEMORY,
    staleTime: 0,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => (waiting(query.state.data?.status) ? scaledInterval(HOME_POLL_MS, getDataSaver()) : false),
  });

export const useTutorRequests = (status: HomeStatus | undefined) =>
  useInfiniteQuery({
    queryKey: hk.tutorList(status),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: TutorRequestPage, all) => nextHomePage(last, all.length),
    queryFn: ({ pageParam }) => fetchTutorRequests(status, pageParam),
    ...MEMORY,
    staleTime: HOME_STALE_MS,
    refetchOnWindowFocus: false,
  });

export const useTutorRequest = (requestId: string | undefined) =>
  useQuery({
    queryKey: hk.tutorOne(requestId ?? ''),
    queryFn: () => fetchTutorRequest(requestId!),
    enabled: !!requestId,
    ...MEMORY,
    staleTime: 0,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => (waiting(query.state.data?.status) || query.state.data?.status === 'ACCEPTED' ? scaledInterval(HOME_POLL_MS, getDataSaver()) : false),
  });
