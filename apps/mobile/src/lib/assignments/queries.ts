import { useInfiniteQuery, useQueries, useQuery, type QueryClient } from '@tanstack/react-query';

import { useCandidateSchoolIds, firstFound } from '@/lib/feed/queries';

import {
  ASSIGNMENTS_GC_MS,
  ASSIGNMENTS_ROOT,
  assignmentKey,
  attemptsKey,
  classListKey,
  extensionsKey,
  groupsKey,
  nextAssignmentsPage,
  probeKey,
  rosterKey,
  studentListKey,
} from './keys';
import { flattenAssignments, flattenEntries, isFeatureOff, mergeRoster } from './model';
import { fetchAssignment, fetchAttempts, fetchClassList, fetchExtensions, fetchGroups, fetchRoster, fetchStudentList } from './requests';
import type { Assignment, AssignmentStatus, ClassPage, RosterPage, StudentEntryPage } from './types';

/**
 * Everything here is memory-only: the keys sit under `assignments`, which `isPersistableAssignmentQuery` keeps out of the persisted
 * cache, and a page that nobody uses is dropped after three minutes. `networkMode: 'online'` pauses a query while the phone is
 * offline, so a screen opened without a connection has nothing to show and says that it needs one (it never falls back to an old
 * copy: there is none).
 */
const MEMORY = { gcTime: ASSIGNMENTS_GC_MS, networkMode: 'online' } as const;

/** A student's work in one school (their own, or a child's for a guardian). */
export function useStudentWork(schoolId: string | undefined, studentId: string | undefined) {
  const query = useInfiniteQuery({
    queryKey: studentListKey(schoolId ?? '', studentId ?? ''),
    enabled: !!schoolId && !!studentId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: StudentEntryPage, all) => nextAssignmentsPage(last, all.length),
    queryFn: ({ pageParam }) => fetchStudentList(schoolId!, studentId!, pageParam),
    staleTime: 30_000,
    retry: (count, error) => !isFeatureOff(error) && count < 2,
    ...MEMORY,
  });
  return { query, entries: flattenEntries(query.data?.pages) };
}

/** The assignments of a class as its teacher sees them (every status the person may read, optionally one). */
export function useClassAssignments(schoolId: string | undefined, classId: string | undefined, status: AssignmentStatus | null) {
  const query = useInfiniteQuery({
    queryKey: classListKey(schoolId ?? '', classId ?? '', status),
    enabled: !!schoolId && !!classId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: ClassPage, all) => nextAssignmentsPage(last, all.length),
    queryFn: ({ pageParam }) => fetchClassList(schoolId!, classId!, status, pageParam),
    staleTime: 30_000,
    retry: (count, error) => !isFeatureOff(error) && count < 2,
    ...MEMORY,
  });
  return { query, assignments: flattenAssignments(query.data?.pages) };
}

/**
 * Whether the school has assignments on for this person: one read of the smallest page. The entry points (a class tile, the
 * student's home card, a child's tile) are shown only after it answered; the API's 403 `assignments.feature_disabled` hides them.
 */
export function useAssignmentsAvailable(target: { schoolId: string; classId: string } | { schoolId: string; studentId: string } | null | undefined): boolean {
  const owner = target ? ('classId' in target ? target.classId : target.studentId) : '';
  const query = useQuery({
    queryKey: probeKey(target?.schoolId ?? '', owner),
    enabled: !!target,
    queryFn: async () => {
      if (!target) return false;
      if ('classId' in target) await fetchClassList(target.schoolId, target.classId, null, undefined, 1);
      else await fetchStudentList(target.schoolId, target.studentId, undefined, 1);
      return true;
    },
    staleTime: 5 * 60_000,
    retry: false,
    ...MEMORY,
  });
  return query.data === true;
}

/** The same probe for several (school, student) pairs, true when any answers (a guardian's child may be in several schools). */
export function useAnyAssignmentsAvailable(targets: readonly { schoolId: string; studentId: string }[]): boolean {
  const results = useQueries({
    queries: targets.map((target) => ({
      queryKey: probeKey(target.schoolId, target.studentId),
      queryFn: async () => {
        await fetchStudentList(target.schoolId, target.studentId, undefined, 1);
        return true;
      },
      staleTime: 5 * 60_000,
      retry: false,
      ...MEMORY,
    })),
  });
  return results.some((result) => result.data === true);
}

export function useAssignmentQuery(schoolId: string | undefined, assignmentId: string | undefined) {
  return useQuery({
    queryKey: assignmentKey(schoolId ?? '', assignmentId ?? ''),
    enabled: !!schoolId && !!assignmentId,
    queryFn: () => fetchAssignment(schoolId!, assignmentId!),
    staleTime: 15_000,
    ...MEMORY,
  });
}

/** An assignment by id alone (a notification may name no school): asks the caller's schools in turn. `null` when none has it. */
export function useAssignmentAnywhere(assignmentId: string | undefined, hint?: string | null, enabled = true) {
  const { ids, ready } = useCandidateSchoolIds(hint);
  return useQuery({
    queryKey: [ASSIGNMENTS_ROOT, 'any', assignmentId ?? '', ids.join(',')],
    enabled: enabled && !!assignmentId && ready,
    queryFn: () => firstFound<Assignment>(ids, (schoolId) => fetchAssignment(schoolId, assignmentId!)),
    retry: false,
    ...MEMORY,
  });
}

/** One student's attempts at one assignment (an empty list when nothing was started). */
export function useAttempts(schoolId: string | undefined, assignmentId: string | undefined, studentId: string | undefined) {
  return useQuery({
    queryKey: attemptsKey(schoolId ?? '', assignmentId ?? '', studentId ?? ''),
    enabled: !!schoolId && !!assignmentId && !!studentId,
    queryFn: () => fetchAttempts(schoolId!, assignmentId!, studentId!),
    staleTime: 15_000,
    ...MEMORY,
  });
}

/** The roster of a reviewing teacher. */
export function useRoster(schoolId: string | undefined, assignmentId: string | undefined, enabled: boolean) {
  const query = useInfiniteQuery({
    queryKey: rosterKey(schoolId ?? '', assignmentId ?? ''),
    enabled: enabled && !!schoolId && !!assignmentId,
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last: RosterPage, all) => nextAssignmentsPage(last, all.length),
    queryFn: ({ pageParam }) => fetchRoster(schoolId!, assignmentId!, pageParam),
    staleTime: 15_000,
    ...MEMORY,
  });
  return { query, entries: mergeRoster(query.data?.pages) };
}

/** The groups of a group assignment, as far as the caller may read them. */
export function useGroups(schoolId: string, assignmentId: string, enabled: boolean) {
  return useQuery({
    queryKey: groupsKey(schoolId, assignmentId),
    enabled,
    queryFn: () => fetchGroups(schoolId, assignmentId),
    staleTime: 15_000,
    ...MEMORY,
  });
}

/** The individual deadlines (a teacher who may change the assignment only). */
export function useExtensions(schoolId: string, assignmentId: string, enabled: boolean) {
  return useQuery({
    queryKey: extensionsKey(schoolId, assignmentId),
    enabled,
    queryFn: async () => (await fetchExtensions(schoolId, assignmentId)).items,
    staleTime: 15_000,
    ...MEMORY,
  });
}

/** After a review, a mark or a hand-in: every list and page starts again from the server. */
export function refreshAssignments(client: QueryClient): Promise<void> {
  return client.invalidateQueries({ queryKey: [ASSIGNMENTS_ROOT] });
}
