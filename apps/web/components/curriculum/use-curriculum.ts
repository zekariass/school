"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { mergePages, nextCursorOf, type PageLike } from "@/lib/feed/pages";
import {
  ck,
  CURRICULUM_GC_MS,
  fetchAdoptions,
  fetchCapabilities,
  fetchEvidence,
  fetchImportRuns,
  fetchLanguages,
  fetchMappings,
  fetchMastery,
  fetchPlatformVersion,
  fetchPlatformVersions,
  fetchSchoolVersions,
  fetchSystemChoices,
  fetchSystems,
  searchObjectives,
  type SearchScope,
  type TopicScope,
  type VersionFilters,
} from "@/lib/curriculum/queries";
import { fetchCountries } from "@/lib/console/queries";
import type { BrowseSource } from "@/lib/curriculum/source";
import type { Evidence, Mastery, Objective, PlatformVersion, Topic } from "@/lib/curriculum/types";

/** Everything read here is kept briefly (three minutes after the screen is left) and nowhere else. */
const base = { gcTime: CURRICULUM_GC_MS, retry: false, staleTime: 30_000 } as const;

// --- the platform editor -------------------------------------------------------------------------------------------

export function useSystems() {
  const result = useInfiniteQuery({
    queryKey: ck.systems,
    queryFn: ({ pageParam }) => fetchSystems(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<unknown>),
    ...base,
  });
  const items = useMemo(() => result.data?.pages.flatMap((p) => p.items) ?? [], [result.data]);
  return { query: result, items };
}

export function usePlatformVersions(filters: VersionFilters) {
  const result = useInfiniteQuery({
    queryKey: ck.versions(filters),
    queryFn: ({ pageParam }) => fetchPlatformVersions(filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<PlatformVersion>),
    ...base,
  });
  const items = useMemo(() => mergePages<PlatformVersion>(result.data?.pages), [result.data]);
  return { query: result, items };
}

export function usePlatformVersion(versionId: string) {
  return useQuery({ queryKey: ck.version(versionId), queryFn: () => fetchPlatformVersion(versionId), ...base, staleTime: 0 });
}

export function useImportRuns(versionId: string) {
  return useQuery({ queryKey: ck.imports(versionId), queryFn: () => fetchImportRuns(versionId), ...base });
}

/** The platform's enabled languages (reference data): a text may be written in any of them. */
export function useLanguages() {
  return useQuery({ queryKey: ck.languages, queryFn: fetchLanguages, ...base, staleTime: 5 * 60_000 });
}

/** The enabled countries (reference data), for the country of an education system. */
export function useCountries() {
  return useQuery({ queryKey: ck.countries, queryFn: fetchCountries, ...base, staleTime: 5 * 60_000 });
}

// --- browsing (the editor's tree and the picker share these) ----------------------------------------------------------

export function useLevels(source: BrowseSource, versionId: string | undefined) {
  return useQuery({ queryKey: source.keys.levels(versionId ?? ""), queryFn: () => source.levels(versionId!), enabled: !!versionId, ...base });
}

export function useSubjects(source: BrowseSource, versionId: string | undefined) {
  return useQuery({ queryKey: source.keys.subjects(versionId ?? ""), queryFn: () => source.subjects(versionId!), enabled: !!versionId, ...base });
}

/** The topics under `scope` (the top level when there is no parent), keyset paged. `enabled` lets a closed node ask for nothing. */
export function useTopics(source: BrowseSource, versionId: string, scope: TopicScope, enabled = true) {
  const result = useInfiniteQuery({
    queryKey: source.keys.topics(versionId, scope),
    queryFn: ({ pageParam }) => source.topics(versionId, scope, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Topic>),
    enabled,
    ...base,
  });
  const items = useMemo(() => mergePages<Topic>(result.data?.pages), [result.data]);
  return { query: result, items };
}

export function useObjectives(source: BrowseSource, versionId: string, topicId: string, enabled = true) {
  const result = useInfiniteQuery({
    queryKey: source.keys.objectives(versionId, topicId),
    queryFn: ({ pageParam }) => source.objectives(versionId, topicId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Objective>),
    enabled,
    ...base,
  });
  const items = useMemo(() => mergePages<Objective>(result.data?.pages), [result.data]);
  return { query: result, items };
}

// --- a school ------------------------------------------------------------------------------------------------------

/** What the person may do: `enabled` is false while the school has the curriculum off (a 403 `curriculum.feature_disabled` for others). */
export function useCurriculumCapabilities(schoolId: string, enabled = true) {
  return useQuery({ queryKey: ck.capabilities(schoolId), queryFn: () => fetchCapabilities(schoolId), enabled, ...base, staleTime: 60_000 });
}

export function useSchoolVersions(schoolId: string, enabled = true) {
  return useQuery({ queryKey: ck.schoolVersions(schoolId), queryFn: () => fetchSchoolVersions(schoolId), enabled, ...base });
}

export function useAdoptions(schoolId: string, enabled = true) {
  return useQuery({ queryKey: ck.adoptions(schoolId), queryFn: () => fetchAdoptions(schoolId), enabled, ...base, staleTime: 0 });
}

export function useSystemChoices(schoolId: string, enabled = true) {
  return useQuery({ queryKey: ck.systemChoices(schoolId), queryFn: () => fetchSystemChoices(schoolId), enabled, ...base, staleTime: 0 });
}

export function useMappings(schoolId: string, enabled = true) {
  return useQuery({ queryKey: ck.mappings(schoolId), queryFn: () => fetchMappings(schoolId), enabled, ...base, staleTime: 0 });
}

/** The search of the picker: nothing is asked for under two characters. */
export function useObjectiveSearch(schoolId: string, text: string, scope: SearchScope, enabled: boolean) {
  const result = useInfiniteQuery({
    queryKey: ck.search(schoolId, text, scope),
    queryFn: ({ pageParam }) => searchObjectives(schoolId, text, scope, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Objective>),
    enabled,
    ...base,
  });
  const items = useMemo(() => mergePages<Objective>(result.data?.pages), [result.data]);
  return { query: result, items };
}

// --- a student's progress (children's data) ---------------------------------------------------------------------------
// Every read of somebody else's progress is counted and audited by the API (and rate limited): nothing refetches by itself
// (no refetch on focus or reconnect), and a screen shows it again only when the person asks.
const progress = { ...base, staleTime: 0, refetchOnWindowFocus: false, refetchOnReconnect: false } as const;

export function useMastery(schoolId: string, studentId: string, subjectId: string | null = null) {
  const result = useInfiniteQuery({
    queryKey: ck.mastery(schoolId, studentId, subjectId),
    queryFn: ({ pageParam }) => fetchMastery(schoolId, studentId, subjectId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Mastery>),
    ...progress,
  });
  // One row per objective: the API sends the current level of each.
  const items = useMemo(() => result.data?.pages.flatMap((p) => p.items) ?? [], [result.data]);
  return { query: result, items };
}

export function useEvidence(schoolId: string, studentId: string, enabled: boolean, subjectId: string | null = null) {
  const result = useInfiniteQuery({
    queryKey: ck.evidence(schoolId, studentId, subjectId),
    queryFn: ({ pageParam }) => fetchEvidence(schoolId, studentId, subjectId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Evidence>),
    enabled,
    ...progress,
  });
  const items = useMemo(() => mergePages<Evidence>(result.data?.pages), [result.data]);
  return { query: result, items };
}
