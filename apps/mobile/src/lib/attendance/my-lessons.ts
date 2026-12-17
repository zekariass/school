import { useQueries } from '@tanstack/react-query';
import type { components } from '@school/api-client';

import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';
import { useSession } from '@/lib/session/session-provider';

import { ATTENDANCE_ROOT } from './keys';

/**
 * "Today's lessons" for taking attendance (M7d with M37): what the caller teaches today in each of their schools, from
 * the school's published timetable (`GET .../attendance/my-lessons`; empty without one, and while the timetable ships
 * off). Memory only, like every attendance query (`isPersistableAttendanceQuery`): it is a list of class names, subjects and
 * times, no child, but a day-old list must never be shown as today's. There is no offline copy: without a connection the
 * card is simply not shown, and the roll itself opens from its own offline copy.
 */

export type MyLesson = components['schemas']['MyLesson'];

/** A lesson of today with the school it belongs to and the zone its times are shown in. */
export interface TodaysLesson extends MyLesson {
  readonly schoolId: string;
  readonly timeZone: string;
}

export const myLessonsKey = (schoolId: string) => [ATTENDANCE_ROOT, 'my-lessons', schoolId] as const;

const STALE_MS = 60_000;
const GC_MS = 5 * 60_000;

/** Today's lessons (the school's today, which the API decides) that the caller may take a roll for, school after school. */
export function useTodaysLessons(schoolIds: readonly string[]): TodaysLesson[] {
  const { status, preview } = useSession();
  const enabled = status === 'signedIn' && !preview;
  const results = useQueries({
    queries: schoolIds.map((schoolId) => ({
      queryKey: myLessonsKey(schoolId),
      enabled,
      queryFn: () => request(async () => unwrap(await api.GET('/api/v1/schools/{schoolId}/attendance/my-lessons', { params: { path: { schoolId } } }))),
      staleTime: STALE_MS,
      gcTime: GC_MS,
      retry: false,
    })),
  });
  return schoolIds.flatMap((schoolId, index) => {
    const data = results[index]?.data;
    return data ? data.lessons.filter((lesson) => lesson.canTake).map((lesson) => ({ ...lesson, schoolId, timeZone: data.timeZone })) : [];
  });
}
