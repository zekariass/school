"use client";

import { useInfiniteQuery, useQueries, useQuery } from "@tanstack/react-query";
import { useMemo } from "react";
import { mergePages, nextCursorOf, type PageLike } from "@/lib/feed/pages";
import {
  ak,
  ASSIGNMENTS_GC_MS,
  fetchAssignment,
  fetchAttempts,
  fetchClassAssignments,
  fetchExtensions,
  fetchGroups,
  fetchObjectives,
  fetchRoster,
  fetchStudentAssignments,
  translateAssignment,
} from "@/lib/assignments/queries";
import { useContentTranslation } from "@/components/translation/use-content-translation";
import { fromItemView } from "@/lib/translation/logic";
import type { Assignment, AssignmentStatus, Extension, StudentAssignmentEntry } from "@/lib/assignments/types";
import { mergeRoster } from "@/lib/assignments/view";

const base = { gcTime: ASSIGNMENTS_GC_MS, retry: false, staleTime: 20_000 } as const;

/** One assignment as the caller may see it (its `capabilities` say what the person may do). */
export function useAssignment(schoolId: string, assignmentId: string) {
  return useQuery({ queryKey: ak.one(schoolId, assignmentId), queryFn: () => fetchAssignment(schoolId, assignmentId), ...base });
}

/** The attempts of one student at an assignment, oldest first. */
export function useAttempts(schoolId: string, assignmentId: string, studentId: string | null) {
  return useQuery({
    queryKey: ak.attempts(schoolId, assignmentId, studentId ?? "none"),
    queryFn: () => fetchAttempts(schoolId, assignmentId, studentId!),
    enabled: !!studentId,
    ...base,
  });
}

/** The class's assignments, keyset paged, merged with duplicates dropped. */
export function useClassAssignments(schoolId: string, classId: string, status?: AssignmentStatus) {
  const query = useInfiniteQuery({
    queryKey: ak.classList(schoolId, classId, status ?? "all"),
    queryFn: ({ pageParam }) => fetchClassAssignments(schoolId, classId, status, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<Assignment>),
    ...base,
  });
  const items = useMemo(() => mergePages<Assignment>(query.data?.pages), [query.data]);
  return { query, items };
}

/** A student's assignments with the student's latest attempt of each. */
export function useStudentAssignments(schoolId: string, studentId: string) {
  const query = useInfiniteQuery({
    queryKey: ak.studentList(schoolId, studentId),
    queryFn: ({ pageParam }) => fetchStudentAssignments(schoolId, studentId, undefined, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last as PageLike<StudentAssignmentEntry & { id: string }>),
    ...base,
  });
  const entries = useMemo(() => {
    const seen = new Set<string>();
    const out: StudentAssignmentEntry[] = [];
    for (const page of query.data?.pages ?? [])
      for (const entry of page.items) {
        if (seen.has(entry.assignment.id)) continue;
        seen.add(entry.assignment.id);
        out.push(entry);
      }
    return out;
  }, [query.data]);
  return { query, entries };
}

/** The addressed students of an assignment with their latest handed-in attempt (a reviewing teacher only). */
export function useRoster(schoolId: string, assignmentId: string, enabled: boolean) {
  const query = useInfiniteQuery({
    queryKey: ak.roster(schoolId, assignmentId),
    queryFn: ({ pageParam }) => fetchRoster(schoolId, assignmentId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    enabled,
    ...base,
  });
  const entries = useMemo(() => mergeRoster(query.data?.pages), [query.data]);
  return { query, entries };
}

/** The groups of a group assignment as the API lets the caller read them. */
export function useGroups(schoolId: string, assignmentId: string, enabled: boolean) {
  return useQuery({ queryKey: ak.groups(schoolId, assignmentId), queryFn: () => fetchGroups(schoolId, assignmentId), enabled, ...base });
}

/** The individual deadlines (reviewing teachers only), keyset paged. */
export function useExtensions(schoolId: string, assignmentId: string, enabled: boolean) {
  const query = useInfiniteQuery({
    queryKey: ak.extensions(schoolId, assignmentId),
    queryFn: ({ pageParam }) => fetchExtensions(schoolId, assignmentId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    enabled,
    ...base,
  });
  const items = useMemo(() => mergePages<Extension>(query.data?.pages), [query.data]);
  return { query, items };
}

export function useAssignmentObjectives(schoolId: string, assignmentId: string, enabled = true) {
  return useQuery({ queryKey: ak.objectives(schoolId, assignmentId), queryFn: () => fetchObjectives(schoolId, assignmentId), enabled, ...base });
}

/**
 * Whether the school behind each (school, student) pair has assignments on: one small read of the student's list each, asked
 * of the API (a school without the feature answers 403 `assignments.feature_disabled`). Used by the navigation to offer the
 * link only where it leads somewhere; while the answers are not in, nothing is offered.
 */
export function useAssignmentsAvailable(targets: readonly { schoolId: string; studentId: string }[]): boolean {
  const results = useQueries({
    queries: targets.map((target) => ({
      queryKey: ak.probe(target.schoolId, target.studentId),
      queryFn: () => fetchStudentAssignments(target.schoolId, target.studentId, undefined, undefined, 1),
      staleTime: 5 * 60_000,
      gcTime: ASSIGNMENTS_GC_MS,
      retry: false,
    })),
  });
  return results.some((r) => r.isSuccess);
}

/**
 * "Translate" for an assignment's title and instructions: offered for a published or closed assignment while the school's
 * assignments area is on (the API decides again); never for anybody's work or feedback.
 */
export function useAssignmentTranslation(assignment: Assignment) {
  return useContentTranslation({
    area: "assignments",
    schoolId: assignment.schoolId,
    allowed: assignment.status === "PUBLISHED" || assignment.status === "CLOSED",
    itemKey: assignment.id,
    translate: async (language) => fromItemView(await translateAssignment(assignment.schoolId, assignment.id, language)),
  });
}
