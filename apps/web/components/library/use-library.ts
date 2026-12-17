"use client";

import { useInfiniteQuery, useQueries, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { mergePages, nextCursorOf, type PageLike } from "@/lib/feed/pages";
import { toQuery, type BrowseFilters } from "@/lib/library/filters";
import {
  fetchAccess,
  fetchCategories,
  fetchCollection,
  fetchCollections,
  fetchLibraryCapabilities,
  fetchResource,
  fetchResourceObjectives,
  fetchResources,
  LIBRARY_GC_MS,
  lk,
} from "@/lib/library/queries";
import type { LibraryCollection, LibraryResource } from "@/lib/library/types";
import { fetchGrades, fetchSubjects } from "@/lib/school/queries";

const base = { gcTime: LIBRARY_GC_MS, retry: false, staleTime: 20_000 } as const;

/** What the person may do in this school's library, and its vocabularies. A 403 `library.feature_disabled` means the school has it off. */
export function useLibraryCapabilities(schoolId: string) {
  return useQuery({ queryKey: lk.capabilities(schoolId), queryFn: () => fetchLibraryCapabilities(schoolId), ...base, staleTime: 60_000 });
}

/**
 * The schools (of the ones asked about) whose library is on for the person: one small read of each school's capabilities
 * (a school that has the library off answers 403 `library.feature_disabled`, a stranger 404). Used by the student and family
 * navigation, so a pill is offered only where it leads to a library; while the answers are not in, nothing is named.
 */
export function useLibrarySchools(schoolIds: readonly string[]): string[] {
  const ids = [...new Set(schoolIds)];
  const results = useQueries({
    queries: ids.map((schoolId) => ({ queryKey: lk.capabilities(schoolId), queryFn: () => fetchLibraryCapabilities(schoolId), ...base, staleTime: 5 * 60_000 })),
  });
  return ids.filter((_, i) => results[i]?.isSuccess);
}

/** The resources the API lists for the filters, keyset paged, merged with duplicates dropped. */
export function useResources(schoolId: string, filters: BrowseFilters, enabled = true) {
  const query = toQuery(filters);
  const result = useInfiniteQuery({
    queryKey: lk.list(schoolId, query),
    queryFn: ({ pageParam }) => fetchResources(schoolId, query, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<LibraryResource>),
    enabled,
    ...base,
  });
  const items = useMemo(() => mergePages<LibraryResource>(result.data?.pages), [result.data]);
  return { query: result, items };
}

/** One resource with its curriculum objectives and what the caller may do with it. */
export function useResource(schoolId: string, resourceId: string) {
  return useQuery({ queryKey: lk.one(schoolId, resourceId), queryFn: () => fetchResource(schoolId, resourceId), ...base });
}

export function useAccessRules(schoolId: string, resourceId: string, enabled: boolean) {
  return useQuery({ queryKey: lk.access(schoolId, resourceId), queryFn: () => fetchAccess(schoolId, resourceId), enabled, ...base, staleTime: 0 });
}

export function useResourceObjectives(schoolId: string, resourceId: string, enabled = true) {
  return useQuery({ queryKey: lk.objectives(schoolId, resourceId), queryFn: () => fetchResourceObjectives(schoolId, resourceId), enabled, ...base });
}

export function useCategories(schoolId: string, enabled = true) {
  return useQuery({ queryKey: lk.categories(schoolId), queryFn: () => fetchCategories(schoolId), enabled, ...base, staleTime: 60_000 });
}

/** The caller's own collections and the school-visible ones. */
export function useCollections(schoolId: string, enabled = true) {
  const result = useInfiniteQuery({
    queryKey: lk.collections(schoolId),
    queryFn: ({ pageParam }) => fetchCollections(schoolId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<LibraryCollection>),
    enabled,
    ...base,
  });
  const items = useMemo(() => mergePages<LibraryCollection>(result.data?.pages), [result.data]);
  return { query: result, items };
}

export function useCollection(schoolId: string, collectionId: string) {
  return useQuery({ queryKey: lk.collection(schoolId, collectionId), queryFn: () => fetchCollection(schoolId, collectionId), ...base });
}

/** The school's grade levels and subjects, for the filters and the form (the same lists as everywhere in the workspace). */
export function useGrades(schoolId: string) {
  return useQuery({ queryKey: lk.grades(schoolId), queryFn: () => fetchGrades(schoolId), gcTime: LIBRARY_GC_MS, staleTime: 5 * 60_000, retry: false });
}

export function useSubjects(schoolId: string) {
  return useQuery({ queryKey: lk.subjects(schoolId), queryFn: () => fetchSubjects(schoolId), gcTime: LIBRARY_GC_MS, staleTime: 5 * 60_000, retry: false });
}
