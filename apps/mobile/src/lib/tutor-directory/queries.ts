import { useInfiniteQuery, useQuery } from '@tanstack/react-query';

import {
  DIRECTORY_GC_MS,
  DIRECTORY_STALE_MS,
  REFERENCE_STALE_MS,
  areasKey,
  capabilitiesKey,
  countriesKey,
  curriculumKey,
  languagesKey,
  nextTutorPage,
  profileKey,
  searchKey,
} from './keys';
import type { SearchParams } from './model';
import { fetchAreas, fetchCapabilities, fetchCountries, fetchCurriculum, fetchLanguages, fetchProfile, searchTutors } from './requests';
import type { SearchResult } from './types';

const MEMORY = { gcTime: DIRECTORY_GC_MS, networkMode: 'online', retry: false } as const;
/** The API limits searches and profile reads per person: nothing here repeats one on its own. */
const COUNTED = { ...MEMORY, staleTime: DIRECTORY_STALE_MS, refetchOnWindowFocus: false, refetchOnReconnect: false } as const;
const REFERENCE = { ...MEMORY, staleTime: REFERENCE_STALE_MS } as const;

export function useDirectoryCapabilities(enabled = true) {
  return useQuery({ queryKey: capabilitiesKey, queryFn: fetchCapabilities, enabled, ...REFERENCE });
}

export function useTutorSearch(params: SearchParams, max: number | undefined) {
  return useInfiniteQuery({
    queryKey: searchKey(params),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: SearchResult, all) => nextTutorPage(last, all.length),
    queryFn: ({ pageParam }) => searchTutors(params, pageParam, max),
    ...COUNTED,
  });
}

export function useTutorProfile(tutorId: string) {
  return useQuery({ queryKey: profileKey(tutorId), queryFn: () => fetchProfile(tutorId), enabled: !!tutorId, ...COUNTED });
}

export const useAreas = (parentId: string | undefined) => useQuery({ queryKey: areasKey(parentId), queryFn: () => fetchAreas(parentId), ...REFERENCE });
export const useCurriculum = () => useQuery({ queryKey: curriculumKey, queryFn: fetchCurriculum, ...REFERENCE });
export const useLanguages = () => useQuery({ queryKey: languagesKey, queryFn: fetchLanguages, ...REFERENCE });
export const useCountries = () => useQuery({ queryKey: countriesKey, queryFn: fetchCountries, ...REFERENCE });
