import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';

import {
  SAVED_STALE_MS,
  SLOTS_STALE_MS,
  TUTORING_GC_MS,
  learnersKey,
  nextSavedPage,
  ownPreviewKey,
  ownProfileKey,
  ownServicesKey,
  savedKey,
  slotsKey,
  timeOffKey,
  tutorCapabilitiesKey,
} from './keys';
import {
  fetchLearners,
  fetchOwnPreview,
  fetchOwnProfile,
  fetchOwnServices,
  fetchSaved,
  fetchSlots,
  fetchTimeOff,
  fetchTutorCapabilities,
  saveTutor,
  unsaveTutor,
} from './requests';
import type { SavedPage } from './types';

const MEMORY = { gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false } as const;

export const useLearners = (enabled = true) => useQuery({ queryKey: learnersKey, queryFn: fetchLearners, enabled, ...MEMORY, staleTime: 30_000 });

/** The tutor's free times of one week for one service and length (asked only while the booking sheet is open and booking is possible). */
export function useSlots(args: { tutorId: string; serviceId: string | undefined; duration: number | undefined; from: string; to: string; enabled: boolean }) {
  const { tutorId, serviceId, duration, from, to, enabled } = args;
  return useQuery({
    queryKey: slotsKey(tutorId, serviceId ?? '', duration ?? 0, from),
    queryFn: () => fetchSlots(tutorId, serviceId!, { duration: duration!, from, to }),
    enabled: enabled && !!serviceId && duration !== undefined,
    ...MEMORY,
    staleTime: SLOTS_STALE_MS,
    refetchOnWindowFocus: false,
  });
}

// --- saved tutors ------------------------------------------------------------------------------------------------------

/** The Saved screen: the saved tutors as directory cards, newest first, a page at a time. */
export const useSavedTutors = () =>
  useInfiniteQuery({
    queryKey: savedKey,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: SavedPage, all) => nextSavedPage(last, all.length),
    queryFn: ({ pageParam }) => fetchSaved(pageParam),
    ...MEMORY,
    staleTime: SAVED_STALE_MS,
    refetchOnWindowFocus: false,
  });

/**
 * The saved state of a tutor and the way to change it. The starting state is the API's `saved` flag of the card or profile in hand;
 * while a change is on its way the heart shows the state asked for, and after it the state the API accepted (until the card is read
 * again). Only the saved list is refreshed afterwards.
 */
export function useSaved(tutorId: string | undefined, initial: boolean | undefined) {
  const client = useQueryClient();
  const [accepted, setAccepted] = useState<{ base: boolean | undefined; value: boolean } | null>(null);
  const change = useMutation({
    gcTime: 0,
    mutationFn: ({ id, saved }: { id: string; saved: boolean }) => (saved ? saveTutor(id) : unsaveTutor(id)),
    onSuccess: (_, { saved }) => {
      setAccepted({ base: initial, value: saved });
      void client.invalidateQueries({ queryKey: savedKey });
    },
  });
  const settled = accepted && accepted.base === initial ? accepted.value : (initial ?? false);
  const saved = change.isPending && change.variables ? change.variables.saved : settled;
  return {
    saved,
    busy: change.isPending,
    error: change.error,
    toggle: () => {
      if (tutorId && !change.isPending) change.mutate({ id: tutorId, saved: !saved });
    },
    reset: change.reset,
  };
}

// --- the tutor's own side ----------------------------------------------------------------------------------------------

export const useTutorCapabilities = () => useQuery({ queryKey: tutorCapabilitiesKey, queryFn: fetchTutorCapabilities, ...MEMORY, staleTime: 5 * 60_000 });
export const useOwnProfile = (enabled = true) => useQuery({ queryKey: ownProfileKey, queryFn: fetchOwnProfile, enabled, ...MEMORY });
export const useOwnServices = () => useQuery({ queryKey: ownServicesKey, queryFn: fetchOwnServices, ...MEMORY });
export const useOwnPreview = () => useQuery({ queryKey: ownPreviewKey, queryFn: fetchOwnPreview, ...MEMORY, staleTime: 60_000 });
export const useTimeOff = () => useQuery({ queryKey: timeOffKey, queryFn: fetchTimeOff, ...MEMORY });
