import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { SAVED_STALE_MS, SLOTS_STALE_MS, TUTORING_GC_MS, learnersKey, ownPreviewKey, ownProfileKey, ownServicesKey, savedKey, slotsKey, timeOffKey, tutorCapabilitiesKey } from './keys';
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
import type { DirectoryCard } from '@/lib/tutor-directory/types';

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

/** Every saved tutor as a directory card, newest first. Only a verified adult may ask; the others never mount it. */
export const useSavedTutors = (enabled = true) => useQuery({ queryKey: savedKey, queryFn: fetchSaved, enabled, ...MEMORY, staleTime: SAVED_STALE_MS, refetchOnWindowFocus: false });

/**
 * The saved state of a tutor and the way to change it. Until the list is read nothing is claimed ("unknown"); while a change is
 * on its way the heart shows the state asked for. The cards carry no saved flag, so the list answers (API gap).
 */
export function useSaved(tutorId: string | undefined) {
  const client = useQueryClient();
  const list = useSavedTutors(!!tutorId);
  const change = useMutation({
    gcTime: 0,
    mutationFn: ({ id, saved }: { id: string; saved: boolean }) => (saved ? saveTutor(id) : unsaveTutor(id)),
    onSuccess: (_, { id, saved }) => {
      if (!saved) client.setQueryData<DirectoryCard[]>(savedKey, (cards) => (cards ?? []).filter((card) => card.tutorId !== id));
      else void client.invalidateQueries({ queryKey: savedKey });
    },
  });
  const known = list.data !== undefined;
  const savedNow = !!tutorId && (list.data ?? []).some((card) => card.tutorId === tutorId);
  const pending = change.isPending && change.variables?.id === tutorId ? change.variables.saved : undefined;
  return {
    known,
    saved: pending ?? savedNow,
    busy: change.isPending,
    error: change.error,
    toggle: () => {
      if (tutorId && known && !change.isPending) change.mutate({ id: tutorId, saved: !savedNow });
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
