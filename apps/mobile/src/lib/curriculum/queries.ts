import { useInfiniteQuery, useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';

import {
  CURRICULUM_GC_MS,
  CURRICULUM_ROOT,
  browseLevelsKey,
  browseObjectivesKey,
  browseSubjectsKey,
  browseTopicsKey,
  browseVersionsKey,
  capabilitiesKey,
  evidenceKey,
  masteryKey,
  nextCurriculumPage,
  objectiveSearchKey,
  progressAvailabilityKey,
} from './keys';
import { mergePages, offersStudent, searchTerm } from './model';
import {
  fetchBrowseLevels,
  fetchBrowseObjectives,
  fetchBrowseSubjects,
  fetchBrowseTopics,
  fetchBrowseVersions,
  fetchCapabilities,
  fetchEvidence,
  fetchMastery,
  fetchProgressAvailability,
  recordMastery,
  searchObjectives,
} from './requests';
import { isFeatureOff, isNothingHere } from './state';
import type { BrowseTopicPage, CurriculumCapabilities, EvidencePage, MasteryLevel, MasteryPage, ObjectivePage } from './types';

/**
 * Everything here is memory-only: the keys sit under `curriculum`, which `isPersistableCurriculumQuery` keeps out of the persisted
 * cache, and a list nobody uses is dropped after three minutes. `networkMode: 'online'` pauses a read while the phone is
 * offline, so a screen opened without a connection has nothing to show and says that it needs one.
 */
const MEMORY = { gcTime: CURRICULUM_GC_MS, networkMode: 'online' } as const;

/** Reads about a child are audited by the API: they are not repeated on focus or reconnect. */
const AUDITED = { ...MEMORY, refetchOnWindowFocus: false, refetchOnReconnect: false } as const;

const retry = (count: number, error: unknown) => !isFeatureOff(error) && !isNothingHere(error) && count < 2;

/** The school's curriculum switch for this person (students and school staff may read it; a guardian gets a 404). */
export function useCapabilities(schoolId: string | undefined) {
  return useQuery({
    queryKey: capabilitiesKey(schoolId ?? ''),
    enabled: !!schoolId,
    queryFn: () => fetchCapabilities(schoolId!),
    staleTime: 5 * 60_000,
    retry: false,
    ...MEMORY,
  });
}

/** Whether one of the student's schools has the curriculum on. Nothing is offered until the API answered so. */
export function useStudentProgressOffered(schoolIds: readonly string[]): boolean {
  const results = useQueries({
    queries: [...new Set(schoolIds)].map((schoolId) => ({
      queryKey: capabilitiesKey(schoolId),
      queryFn: () => fetchCapabilities(schoolId),
      staleTime: 5 * 60_000,
      retry: false,
      ...MEMORY,
    })),
  });
  return results.some((result) => offersStudent(result.data));
}

/**
 * Whether one of a child's schools shows the child's progress to this guardian: the API's on/off answer for a guardian of the
 * child (`progress-availability`, true while the school has the curriculum on). A link without academics, a restricted or ended
 * one and a child who left answer 404 and offer nothing; nothing is shown until the API answered. It reads no level, so it is not
 * audited and may be repeated; it is cached for five minutes.
 */
export function useGuardianProgressOffered(targets: readonly { schoolId: string; studentId: string }[]): boolean {
  const results = useQueries({
    queries: targets.map((target) => ({
      queryKey: progressAvailabilityKey(target.schoolId, target.studentId),
      queryFn: () => fetchProgressAvailability(target.schoolId, target.studentId),
      staleTime: 5 * 60_000,
      retry: false,
      ...MEMORY,
    })),
  });
  return results.some((result) => result.data?.progressAvailable === true);
}

/** The levels a teacher decided for one student, by objective (the API's order), paged. */
export function useMastery(schoolId: string, studentId: string) {
  const query = useInfiniteQuery({
    queryKey: masteryKey(schoolId, studentId),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: MasteryPage, all) => nextCurriculumPage(last, all.length),
    queryFn: ({ pageParam }) => fetchMastery(schoolId, studentId, pageParam),
    staleTime: 60_000,
    retry,
    ...AUDITED,
  });
  return { query, items: mergePages(query.data?.pages) };
}

/** The evidence behind the levels, newest first, read only once the person opens its tab (every read is audited). */
export function useEvidence(schoolId: string, studentId: string, enabled: boolean) {
  const query = useInfiniteQuery({
    queryKey: evidenceKey(schoolId, studentId),
    enabled,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: EvidencePage, all) => nextCurriculumPage(last, all.length),
    queryFn: ({ pageParam }) => fetchEvidence(schoolId, studentId, pageParam),
    staleTime: 60_000,
    retry,
    ...AUDITED,
  });
  return { query, items: mergePages(query.data?.pages) };
}

/** A value that follows `value` after it has been still for `delayMs` (so a search is not asked for every keystroke). */
export function useDebounced<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(value), delayMs);
    return () => clearTimeout(timer);
  }, [value, delayMs]);
  return debounced;
}

/** The objectives a teacher may choose for a decision: asked once the typed text is long enough and has been still for a moment. */
export function useObjectiveSearch(schoolId: string, typed: string) {
  const term = searchTerm(useDebounced(typed, 350));
  return useQuery({
    queryKey: objectiveSearchKey(schoolId, term ?? ''),
    enabled: term !== null,
    queryFn: () => searchObjectives(schoolId, term!),
    staleTime: 60_000,
    retry: false,
    gcTime: 60_000,
    networkMode: 'online',
  });
}

// --- the browse tree of the objective picker -------------------------------------------------------------------------------------
// Reference data of the school's curriculum (no child's data), kept in memory like everything under the root. Each list is asked
// for when the person opens it.

const BROWSE = { staleTime: 5 * 60_000, retry: false, ...MEMORY } as const;

/** The versions the school may browse; the tree offers the ones in force today. */
export function useBrowseVersions(schoolId: string, enabled: boolean) {
  return useQuery({ queryKey: browseVersionsKey(schoolId), enabled, queryFn: () => fetchBrowseVersions(schoolId), ...BROWSE });
}

export function useBrowseSubjects(schoolId: string, versionId: string | null) {
  return useQuery({ queryKey: browseSubjectsKey(schoolId, versionId ?? ''), enabled: !!versionId, queryFn: () => fetchBrowseSubjects(schoolId, versionId!), ...BROWSE });
}

export function useBrowseLevels(schoolId: string, versionId: string | null, enabled: boolean) {
  return useQuery({ queryKey: browseLevelsKey(schoolId, versionId ?? ''), enabled: enabled && !!versionId, queryFn: () => fetchBrowseLevels(schoolId, versionId!), ...BROWSE });
}

/** The topics of a subject and grade (the top-level ones, or the children of `parentTopicId`), paged. */
export function useBrowseTopics(
  schoolId: string,
  scope: { versionId: string | null; subjectId: string | null; levelId: string | null; parentTopicId: string | null; enabled?: boolean },
) {
  const ready = (scope.enabled ?? true) && !!scope.versionId && !!scope.subjectId && !!scope.levelId;
  const query = useInfiniteQuery({
    queryKey: browseTopicsKey(schoolId, scope.versionId ?? '', scope.subjectId ?? '', scope.levelId ?? '', scope.parentTopicId),
    enabled: ready,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: BrowseTopicPage, all) => nextCurriculumPage(last, all.length),
    queryFn: ({ pageParam }) =>
      fetchBrowseTopics(schoolId, { versionId: scope.versionId!, subjectId: scope.subjectId!, levelId: scope.levelId!, parentTopicId: scope.parentTopicId ?? undefined }, pageParam),
    ...BROWSE,
  });
  return { query, items: mergePages(query.data?.pages) };
}

/** The objectives directly under one topic, paged. */
export function useBrowseObjectives(schoolId: string, versionId: string | null, topicId: string | null) {
  const query = useInfiniteQuery({
    queryKey: browseObjectivesKey(schoolId, versionId ?? '', topicId ?? ''),
    enabled: !!versionId && !!topicId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: ObjectivePage, all) => nextCurriculumPage(last, all.length),
    queryFn: ({ pageParam }) => fetchBrowseObjectives(schoolId, versionId!, topicId!, pageParam),
    ...BROWSE,
  });
  return { query, items: mergePages(query.data?.pages) };
}

/** Pull to refresh: everything of curriculum progress starts again from the server. */
export function useRefreshCurriculum(): () => Promise<void> {
  const client = useQueryClient();
  return () => client.invalidateQueries({ queryKey: [CURRICULUM_ROOT] });
}

/**
 * Records one decision. The sheet makes one `Idempotency-Key` per user action and reuses it for a retry of the same decision
 * (`gcTime: 0`: no variables stay behind). A success drops what was read about that student so the list shows the new level.
 */
export function useRecordMastery(schoolId: string) {
  const client = useQueryClient();
  return useMutation({
    gcTime: 0,
    networkMode: 'always',
    retry: false,
    mutationFn: ({ studentId, objectiveId, level, basisNote, idempotencyKey }: { studentId: string; objectiveId: string; level: MasteryLevel; basisNote: string | undefined; idempotencyKey: string }) =>
      recordMastery(schoolId, { studentId, objectiveId, level, basisNote }, { idempotencyKey }),
    onSuccess: (_result, variables) => client.invalidateQueries({ queryKey: masteryKey(schoolId, variables.studentId) }),
  });
}

export type { CurriculumCapabilities };
