import { useQueries, useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';

import { useMe } from '@/lib/auth/use-me';
import { useMyChildren } from '@/lib/family/queries';
import { useSession } from '@/lib/session/session-provider';

import { CAPABILITIES_STALE_MS, TIMETABLE_GC_MS, TIMETABLE_STALE_MS, capabilitiesKey, classWeekKey, myWeekKey } from './keys';
import type { TimetableCapabilities } from './lessons';
import { fetchCapabilities, fetchClassWeek, fetchMyLessons } from './requests';
import { candidateSchools, enabledSchools, toChildRefs, type ChildRef, type SchoolRef, type TimetableSchool } from './schools';
import { weekWindow } from './week';

/**
 * Everything here is memory-only: the keys sit under `timetable`, which `isPersistableTimetableQuery` keeps out of the persisted
 * cache, and a week nobody looks at is dropped after a few minutes. There is no offline timetable: without a connection the
 * screens say so and show nothing old.
 */

/** Only a real signed-in account has a timetable (not the developer preview, which has no tokens). */
export function useTimetableEnabled(): boolean {
  const { status, preview } = useSession();
  return status === 'signedIn' && !preview;
}

/** The capabilities of several schools, one query each (shared by every screen that asks about the same school). */
export function useCapabilitiesOf(schools: readonly SchoolRef[]) {
  const enabled = useTimetableEnabled();
  const results = useQueries({
    queries: schools.map((school) => ({
      queryKey: capabilitiesKey(school.id),
      enabled,
      queryFn: () => fetchCapabilities(school.id),
      staleTime: CAPABILITIES_STALE_MS,
      gcTime: TIMETABLE_GC_MS,
      retry: false,
    })),
  });
  const map = new Map<string, TimetableCapabilities | undefined>();
  schools.forEach((school, index) => map.set(school.id, results[index]?.data));
  return { capabilities: map, pending: results.some((result) => result.isPending && result.fetchStatus !== 'idle') };
}

/** The capabilities of one school (menus and entry points; the API stays the authority). */
export function useTimetableCapabilities(schoolId: string | undefined) {
  const enabled = useTimetableEnabled();
  return useQuery({
    queryKey: capabilitiesKey(schoolId ?? ''),
    enabled: enabled && !!schoolId,
    queryFn: () => fetchCapabilities(schoolId!),
    staleTime: CAPABILITIES_STALE_MS,
    gcTime: TIMETABLE_GC_MS,
    retry: false,
  });
}

/**
 * The schools of the person that have the timetable on, and (for a guardian) the children they may see lessons of. Nothing is
 * offered until the capabilities of a school say `enabled`.
 */
export function useTimetableSchools(): { schools: TimetableSchool[]; children: ChildRef[]; guardian: boolean; pending: boolean } {
  const { activeRole } = useSession();
  const guardian = activeRole === 'guardian';
  const me = useMe();
  const family = useMyChildren(guardian);
  const children = useMemo(() => toChildRefs(family.data?.children ?? []), [family.data]);
  const candidates = useMemo(() => candidateSchools(guardian ? 'guardian' : 'other', me.data?.memberships ?? [], children), [guardian, me.data, children]);
  const { capabilities, pending } = useCapabilitiesOf(candidates);
  const schools = useMemo(() => enabledSchools(candidates, capabilities), [candidates, capabilities]);
  return { schools, children, guardian, pending: pending || (guardian ? family.isPending : me.isPending) };
}

/** The caller's own lessons of one week (a guardian names the child). */
export function useMyWeek(schoolId: string | undefined, studentId: string | null, anchor: string, enabled = true) {
  const signedIn = useTimetableEnabled();
  const { from, to } = weekWindow(anchor);
  return useQuery({
    queryKey: myWeekKey(schoolId ?? '', studentId, from),
    enabled: signedIn && enabled && !!schoolId,
    queryFn: () => fetchMyLessons(schoolId!, from, to, studentId),
    staleTime: TIMETABLE_STALE_MS,
    gcTime: TIMETABLE_GC_MS,
    retry: false,
    placeholderData: (previous, previousQuery) =>
      previousQuery && previousQuery.queryKey[2] === schoolId && previousQuery.queryKey[3] === (studentId ?? 'self') ? previous : undefined,
  });
}

/** One class's week (Monday to Sunday) around `anchor`. */
export function useClassWeek(schoolId: string | undefined, classId: string | undefined, anchor: string, enabled = true) {
  const signedIn = useTimetableEnabled();
  const { from } = weekWindow(anchor);
  return useQuery({
    queryKey: classWeekKey(schoolId ?? '', classId ?? '', from),
    enabled: signedIn && enabled && !!schoolId && !!classId,
    queryFn: () => fetchClassWeek(schoolId!, classId!, from),
    staleTime: TIMETABLE_STALE_MS,
    gcTime: TIMETABLE_GC_MS,
    retry: false,
    placeholderData: (previous, previousQuery) =>
      previousQuery && previousQuery.queryKey[2] === schoolId && previousQuery.queryKey[3] === classId ? previous : undefined,
  });
}
