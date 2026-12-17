import { useInfiniteQuery, useQueries, useQuery } from '@tanstack/react-query';

import { useMe } from '@/lib/auth/use-me';
import { useMyChildren } from '@/lib/family/queries';
import { flattenPages, type Pages } from '@/lib/feed/pages';
import { useSession } from '@/lib/session/session-provider';

import { LIBRARY_GC_MS, capabilitiesKey, categoriesKey, collectionKey, collectionsKey, nextLibraryPage, resourceKey, resourcesKey } from './keys';
import { fetchCategories, fetchLibraryCapabilities, fetchLibraryCollection, fetchLibraryCollections, fetchResource, fetchResources } from './requests';
import { librarySchools } from './model';
import type { LibraryCollection, LibraryCollectionPage, LibraryResource, LibraryResourcePage } from './types';

/** Memory only (see keys.ts); `networkMode: 'online'` so an offline phone says so instead of showing anything old. */
const MEMORY = { gcTime: LIBRARY_GC_MS, networkMode: 'online' } as const;

/**
 * The caller's schools whose library answered. A school with the library off (403) or that does not count the caller as a
 * member (404) is simply not offered.
 */
export function useLibrarySchools() {
  const me = useMe();
  const { activeRole } = useSession();
  const children = useMyChildren(activeRole === 'guardian');
  const schools = librarySchools(me.data?.memberships, children.data?.children);
  const answers = useQueries({
    queries: schools.map((school) => ({
      queryKey: capabilitiesKey(school.id),
      queryFn: () => fetchLibraryCapabilities(school.id),
      staleTime: 2 * 60_000,
      retry: false,
      ...MEMORY,
    })),
  });
  return {
    schools: schools.filter((_, index) => answers[index]?.data !== undefined),
    capabilities: (schoolId: string) => answers[schools.findIndex((school) => school.id === schoolId)]?.data,
    pending: me.isPending || answers.some((answer) => answer.isLoading),
    paused: answers.some((answer) => answer.fetchStatus === 'paused'),
  };
}

export function useResources(schoolId: string, filter: { q: string; type: string; categoryId: string }) {
  const query = useInfiniteQuery({
    queryKey: resourcesKey(schoolId, filter.q, filter.type, filter.categoryId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: LibraryResourcePage, all) => nextLibraryPage(last, all.length),
    queryFn: ({ pageParam }) => fetchResources(schoolId, filter, pageParam),
    staleTime: 30_000,
    ...MEMORY,
  });
  return { query, resources: flattenPages(query.data as Pages<LibraryResource> | undefined) };
}

export function useLibraryCollections(schoolId: string) {
  const query = useInfiniteQuery({
    queryKey: collectionsKey(schoolId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: LibraryCollectionPage, all) => nextLibraryPage(last, all.length),
    queryFn: ({ pageParam }) => fetchLibraryCollections(schoolId, pageParam),
    staleTime: 30_000,
    ...MEMORY,
  });
  return { query, collections: flattenPages(query.data as Pages<LibraryCollection> | undefined) };
}

export const useCategories = (schoolId: string) =>
  useQuery({ queryKey: categoriesKey(schoolId), queryFn: () => fetchCategories(schoolId), staleTime: 5 * 60_000, ...MEMORY });

export const useResource = (schoolId: string, resourceId: string) =>
  useQuery({ queryKey: resourceKey(schoolId, resourceId), queryFn: () => fetchResource(schoolId, resourceId), staleTime: 15_000, retry: false, ...MEMORY });

export const useLibraryCollection = (schoolId: string, collectionId: string) =>
  useQuery({ queryKey: collectionKey(schoolId, collectionId), queryFn: () => fetchLibraryCollection(schoolId, collectionId), staleTime: 15_000, retry: false, ...MEMORY });
